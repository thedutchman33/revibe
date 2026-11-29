package com.revibe.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Android artwork loader backed by the one shared Coil [ImageLoader].
 *
 * The shared ArtworkLoader contract only needs an [ImageBitmap] plus a palette;
 * Coil still owns the memory cache, disk cache, request coalescing and HTTP
 * policy. Requests use the stable [canonicalArtworkKey] for disk and memory keys,
 * try the existing Revibe rendition candidates, reject undersized images and
 * fall back to the retained cover before returning null.
 */
class AndroidArtworkLoader(
    context: Context,
    private val imageLoader: ImageLoader,
    private val retained: RetainedArtworkStore,
) : ArtworkLoader {

    private val appContext = context.applicationContext
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<LoadedArtwork?>>()

    override suspend fun load(url: String?, sizePx: Int): LoadedArtwork? {
        if (url.isNullOrBlank()) return null
        val size = sizePx.coerceIn(48, MAX_DECODE_PX)
        val key = "${canonicalArtworkKey(url)}@$size"

        // Palette sampling and cards can ask for the same cover at the same time.
        // Share one decode instead of queueing two identical network requests.
        val deferred = CompletableDeferred<LoadedArtwork?>()
        val existing = inFlight.putIfAbsent(key, deferred)
        if (existing != null) return existing.await()

        val loaded = try {
            withContext(NonCancellable) { loadInternal(url, size) }
        } catch (_: Throwable) {
            null
        } finally {
            inFlight.remove(key, deferred)
        }
        deferred.complete(loaded)
        return loaded
    }

    private suspend fun loadInternal(url: String, sizePx: Int): LoadedArtwork? {
        val candidates = artworkLoadCandidates(highResolutionArtworkUrl(url))
        candidates.forEachIndexed { index, candidate ->
            val request = request(candidate, url, sizePx, index)
            val success = runCatching { imageLoader.execute(request) }.getOrNull() as? SuccessResult
            val image = success?.image ?: return@forEachIndexed
            val minimum = if (sizePx >= LARGE_ARTWORK_REQUEST_PX) MIN_LARGE_ARTWORK_PX else MIN_ARTWORK_PX
            if (image.width < minimum || image.height < minimum) return@forEachIndexed
            val bitmap = runCatching { image.toBitmap() }.getOrNull() ?: return@forEachIndexed
            return loaded(bitmap)
        }

        // A request can be served before the fallback interceptor is installed
        // (for example from a fresh inline loader in a test). Check the retained
        // file directly as the final step.
        val file = retained.existingFile(url) ?: return null
        val request = ImageRequest.Builder(appContext)
            .data(file)
            .size(sizePx)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
        val success = runCatching { imageLoader.execute(request) }.getOrNull() as? SuccessResult
        val bitmap = success?.image?.let { runCatching { it.toBitmap() }.getOrNull() } ?: return null
        return loaded(bitmap)
    }

    private fun request(candidate: String, original: String, sizePx: Int, index: Int): ImageRequest {
        val canonical = canonicalArtworkKey(original)
        val data = when {
            candidate.startsWith("/") -> File(candidate)
            else -> candidate
        }
        return ImageRequest.Builder(appContext)
            .data(data)
            .size(sizePx)
            .allowHardware(false)
            .diskCacheKey(if (index == 0) canonical else fallbackArtworkKey(original, index))
            .memoryCacheKey("revibe-artwork:$canonical@$sizePx#${index}")
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .build()
    }

    private fun loaded(bitmap: Bitmap): LoadedArtwork {
        val (dominant, secondary) = palette(bitmap)
        return LoadedArtwork(bitmap.asImageBitmap(), dominant, secondary)
    }

    /**
     * Material-style seed extraction: saturated pixels win over the large grey
     * backgrounds album covers often have, and near-black/white samples are
     * down-weighted so they cannot flatten the accent.
     */
    private fun palette(bitmap: Bitmap): Pair<Color, Color> {
        val source = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
        val hsv = FloatArray(3)
        val bins = 12
        val weight = FloatArray(bins)
        val count = IntArray(bins)
        val sums = Array(bins) { LongArray(3) }
        var totalWeight = 0f
        var totalR = 0L
        var totalG = 0L
        var totalB = 0L
        var totalCount = 0
        val stepX = max(1, source.width / 32)
        val stepY = max(1, source.height / 32)
        var y = 0
        while (y < source.height) {
            var x = 0
            while (x < source.width) {
                val pixel = source.getPixel(x, y)
                if (AndroidColor.alpha(pixel) >= 200) {
                    AndroidColor.colorToHSV(pixel, hsv)
                    val bin = ((hsv[0] / 30f).toInt()).coerceIn(0, bins - 1)
                    val sampleWeight = (0.12f + hsv[1] * 1.6f) * (0.35f + hsv[2] * 0.9f)
                    weight[bin] += sampleWeight
                    count[bin]++
                    sums[bin][0] += AndroidColor.red(pixel).toLong()
                    sums[bin][1] += AndroidColor.green(pixel).toLong()
                    sums[bin][2] += AndroidColor.blue(pixel).toLong()
                    totalWeight += sampleWeight
                    totalR += AndroidColor.red(pixel)
                    totalG += AndroidColor.green(pixel)
                    totalB += AndroidColor.blue(pixel)
                    totalCount++
                }
                x += stepX
            }
            y += stepY
        }
        if (totalCount == 0) return ArtworkPaletteDefaults.dominant to ArtworkPaletteDefaults.secondary

        val best = weight.indices.maxByOrNull { weight[it] }?.takeIf { weight[it] > totalWeight * 0.12f }
        val seed = if (best != null && count[best] > 0) {
            Color(
                (sums[best][0] / count[best]).toInt(),
                (sums[best][1] / count[best]).toInt(),
                (sums[best][2] / count[best]).toInt(),
            )
        } else {
            Color((totalR / totalCount).toInt(), (totalG / totalCount).toInt(), (totalB / totalCount).toInt())
        }

        val values = FloatArray(3)
        AndroidColor.colorToHSV(
            AndroidColor.rgb(
                (seed.red * 255f).toInt().coerceIn(0, 255),
                (seed.green * 255f).toInt().coerceIn(0, 255),
                (seed.blue * 255f).toInt().coerceIn(0, 255),
            ),
            values,
        )
        val hue = values[0]
        var saturation = values[1]
        var value = values[2]
        if (saturation < 0.12f) saturation = 0.34f
        saturation = max(saturation, 0.44f).coerceAtMost(0.92f)
        value = value.coerceIn(0.58f, 0.92f)
        val dominant = Color(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
        val secondary = Color(
            AndroidColor.HSVToColor(
                floatArrayOf((hue + 34f) % 360f, saturation * 0.72f, value * 0.36f),
            ),
        )
        return dominant to secondary
    }

    private companion object {
        const val MIN_ARTWORK_PX = 48
        const val MIN_LARGE_ARTWORK_PX = 160
        const val LARGE_ARTWORK_REQUEST_PX = 256
        const val MAX_DECODE_PX = 1600
    }
}
