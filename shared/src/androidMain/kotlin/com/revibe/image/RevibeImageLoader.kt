@file:OptIn(coil3.annotation.ExperimentalCoilApi::class)

package com.revibe.image

import android.content.Context
import android.util.Log
import coil3.EventListener
import coil3.ImageLoader
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.disk.DiskCache
import coil3.size.Dimension
import kotlin.math.max
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Path.Companion.toPath
import okio.buffer
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor as OkHttpInterceptor

/**
 * One process-wide Coil loader for every Android artwork surface.
 *
 * It owns the memory cache, the disk cache, HTTP policy and the fallback chain:
 *
 * 1. The requested URL.
 * 2. The bar-free lower renditions for YouTube video frames.
 * 3. A retained cover on disk, keyed by the stable artwork identity.
 *
 * Identical simultaneous fetches are coalesced by Coil's network fetcher, and
 * responses are rejected if they are not HTTPS or exceed the artwork size cap.
 */
fun createRevibeImageLoader(
    context: Context,
    appVersion: String,
    retainedArtwork: RetainedArtworkStore,
): ImageLoader {
    val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(ArtworkHttpInterceptor(appVersion))
        .build()

    return ImageLoader.Builder(context.applicationContext)
        .components {
            // Interceptor order is outermost first: fallback sees validation errors.
            add(RetainedArtworkInterceptor(retainedArtwork))
            add(ArtworkValidationInterceptor())
            add(
                OkHttpNetworkFetcherFactory(
                    callFactory = { client },
                    concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() },
                ),
            )
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizeBytes((Runtime.getRuntime().maxMemory() * MEMORY_CACHE_FRACTION).toLong())
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("artwork-cache").absolutePath.toPath())
                .maxSizeBytes(DISK_CACHE_BYTES)
                .build()
        }
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(CachePolicy.ENABLED)
        .eventListener(
            object : EventListener() {
                override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                    val url = request.data as? String
                    if (url != null) retainedArtwork.capture(url, result.image)
                }

                override fun onError(request: ImageRequest, result: ErrorResult) {
                    Log.w("RevibeArtwork", "Failed to load ${request.data}", result.throwable)
                }
            },
        )
        .build()
}

/**
 * Keeps the full-resolution entry separate from a lower rendition, converts a
 * failed network load into the retained cover, and records new covers for the
 * next offline session.
 */
private class RetainedArtworkInterceptor(
    private val retained: RetainedArtworkStore,
) : Interceptor {

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val source = request.data as? String
        if (source == null || !source.startsWith("https://", ignoreCase = true)) {
            return chain.proceed()
        }

        val result = chain.proceed()
        if (result is SuccessResult) return result

        // YouTube's promoted maxres frame does not exist for every video. The
        // existing Revibe candidate list supplies hq/mq before we give up.
        val candidates = artworkLoadCandidates(highResolutionArtworkUrl(source))
            .filter { it != source && it != request.data }
        candidates.forEachIndexed { index, candidate ->
            val retry = chain.withRequest(
                request.newBuilder()
                    .data(candidate)
                    .diskCacheKey(fallbackArtworkKey(source, index + 1))
                    .memoryCacheKey(null as String?)
                    .build(),
            ).proceed()
            if (retry is SuccessResult) return retry.copy(request = request)
        }

        val file = retained.existingFile(source) ?: return result
        val fallback = chain.withRequest(
            request.newBuilder()
                .data(file)
                .diskCacheKey(null)
                .memoryCacheKey(null as String?)
                .build(),
        ).proceed()
        return if (fallback is SuccessResult) fallback.copy(request = request) else result
    }
}

/**
 * A 1x1 tracking pixel or a truncated response is not a cover. Reject it so the
 * fallback chain can look for the next rendition or the retained file.
 */
private class ArtworkValidationInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val result = chain.proceed()
        if (result is SuccessResult) {
            val target = max(
                (chain.size.width as? Dimension.Pixels)?.px ?: 0,
                (chain.size.height as? Dimension.Pixels)?.px ?: 0,
            )
            // A 64 px thumbnail is acceptable in a 48 dp row, but not stretched
            // across the player or used as a full-screen blurred background.
            val minimum = if (target >= LARGE_ARTWORK_REQUEST_PX) MIN_LARGE_ARTWORK_PX else MIN_ARTWORK_PX
            if (result.image.width < minimum || result.image.height < minimum) {
                return ErrorResult(
                    image = null,
                    request = result.request,
                    throwable = IOException("Artwork is smaller than ${minimum}px for a ${target}px request"),
                )
            }
        }
        return result
    }
}

/**
 * Only HTTPS artwork is fetched, responses are capped at 12 MiB, and a transient
 * 5xx/429 gets one cheap retry. YouTube's image CDN occasionally rate-limits
 * bursts while a library screen is populating.
 */
private class ArtworkHttpInterceptor(
    private val appVersion: String,
) : OkHttpInterceptor {

    override fun intercept(chain: OkHttpInterceptor.Chain): okhttp3.Response {
        val url = chain.request().url
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw IOException("Remote artwork URL is not trusted")
        }
        val request = chain.request().newBuilder()
            .header("User-Agent", "Revibe/$appVersion (Android)")
            .header("Accept", "image/webp,image/jpeg,image/png,*/*")
            .header("Referer", "https://music.youtube.com/")
            .build()
        var response = chain.proceed(request)
        var attempt = 0
        while (response.code in RETRYABLE_CODES && attempt < MAX_RETRIES) {
            val waitMs = response.header("Retry-After")?.toLongOrNull()?.times(1_000L)
                ?.coerceIn(150L, 1_500L)
                ?: if (attempt == 0) 250L else 750L
            response.close()
            attempt++
            Thread.sleep(waitMs)
            response = chain.proceed(request)
        }
        val body = response.body
        if (body.contentLength() > MAX_ARTWORK_BYTES) {
            response.close()
            throw IOException("Artwork exceeds the response size limit")
        }

        var read = 0L
        val limited = object : okio.ForwardingSource(body.source()) {
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val count = super.read(sink, minOf(byteCount, MAX_ARTWORK_BYTES + 1 - read))
                if (count > 0) read += count
                if (read > MAX_ARTWORK_BYTES) {
                    throw IOException("Artwork exceeds the response size limit")
                }
                return count
            }
        }.buffer()
        return response.newBuilder()
            .body(limited.asResponseBody(body.contentType(), body.contentLength()))
            .build()
    }

    private companion object {
        const val MAX_RETRIES = 2
        val RETRYABLE_CODES = setOf(408, 429, 500, 502, 503, 504)
    }
}

private const val MIN_ARTWORK_PX = 48
private const val MIN_LARGE_ARTWORK_PX = 160
private const val LARGE_ARTWORK_REQUEST_PX = 256
private const val MAX_ARTWORK_BYTES = 12L * 1024 * 1024
private const val DISK_CACHE_BYTES = 256L * 1024 * 1024
private const val MEMORY_CACHE_FRACTION = 0.25
