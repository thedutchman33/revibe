@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.image

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import com.revibe.ui.theme.RevibeColors
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.reinterpret

/**
 * Artwork loader for iOS. Decoding and palette extraction use Skia, which
 * Compose already links on every target, so no image library is added.
 * Network bytes are cached under the app's Caches directory and pruned by count.
 */
class IosArtworkLoader(
    private val client: HttpClient,
) : ArtworkLoader {

    private val memory = mutableMapOf<String, LoadedArtwork>()
    private val inFlight = mutableSetOf<String>()
    private val cacheDir: String = run {
        val base = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
        val root = base ?: "/tmp"
        "$root/revibe-artwork".also { NSFileManager.defaultManager.createDirectoryAtPath(it, true, null, null) }
    }

    override suspend fun load(url: String?, sizePx: Int): LoadedArtwork? {
        if (url.isNullOrBlank()) return null
        val key = "$sizePx|$url"
        memory[key]?.let { return it }

        val gate = inFlight.add(key)
        if (!gate) {
            repeat(40) {
                delay(50)
                memory[key]?.let { return it }
            }
            return null
        }

        return try {
            val bytes = readBytes(url) ?: return null
            val artwork = withContext(Dispatchers.Default) { decode(bytes) } ?: return null
            memory[key] = artwork
            if (memory.size > 90) {
                memory.keys.take(memory.size - 90).forEach(memory::remove)
            }
            artwork
        } finally {
            inFlight.remove(key)
        }
    }

    private suspend fun readBytes(url: String): ByteArray? {
        val cached = "$cacheDir/${cacheName(url)}"
        (NSFileManager.defaultManager.contentsAtPath(cached) as? NSData)?.let { data ->
            data.toByteArray()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        for (candidate in artworkLoadCandidates(url)) {
            val response: HttpResponse = runCatching { client.get(candidate) }.getOrNull() ?: continue
            if (!response.status.isSuccess()) continue
            val bytes = runCatching { response.body<ByteArray>() }.getOrNull() ?: continue
            if (bytes.isEmpty()) continue
            withContext(Dispatchers.Default) { writeCache(cached, bytes) }
            return bytes
        }
        return null
    }

    private fun writeCache(path: String, bytes: ByteArray) {
        runCatching {
            bytes.toNSData().writeToFile(path, atomically = true)
            val files = NSFileManager.defaultManager.contentsOfDirectoryAtPath(cacheDir, null)
                ?.filterIsInstance<String>()
                .orEmpty()
            if (files.size > MAX_FILES) {
                files.take(files.size - MAX_FILES).forEach { name ->
                    NSFileManager.defaultManager.removeItemAtPath("$cacheDir/$name", null)
                }
            }
        }
    }

    private fun decode(bytes: ByteArray): LoadedArtwork? = runCatching {
        val image = Image.makeFromEncoded(bytes)
        val bitmap: ImageBitmap = image.toComposeImageBitmap()
        val (dominant, secondary) = palette(bitmap)
        LoadedArtwork(bitmap, dominant, secondary)
    }.getOrNull()

    private fun palette(bitmap: ImageBitmap): Pair<Color, Color> {
        val pixels = runCatching { bitmap.toPixelMap() }.getOrNull()
            ?: return RevibeColors.Accent to RevibeColors.Surface
        val steps = 18
        var bestScore = -1f
        var best = RevibeColors.Accent
        for (y in 0 until steps) {
            for (x in 0 until steps) {
                val px = (x * (pixels.width - 1) / (steps - 1)).coerceAtLeast(0)
                val py = (y * (pixels.height - 1) / (steps - 1)).coerceAtLeast(0)
                val color = pixels[px, py]
                if (color.alpha < 0.5f) continue
                val max = maxOf(color.red, color.green, color.blue)
                val min = minOf(color.red, color.green, color.blue)
                val saturation = if (max <= 0f) 0f else (max - min) / max
                val score = saturation * 1.5f + max * 0.25f
                if (score > bestScore && max > 0.10f) {
                    bestScore = score
                    best = color
                }
            }
        }
        if (bestScore < 0.08f) return RevibeColors.Accent to RevibeColors.Surface
        val accent = brighten(best)
        return accent to lerp(accent, Color(0xFF0A0B0C), 0.78f)
    }

    private fun brighten(color: Color): Color {
        val luminance = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
        val factor = if (luminance < 0.58f && luminance > 0.02f) (0.58f / luminance).coerceAtMost(2.4f) else 1f
        return Color(
            red = (color.red * factor).coerceIn(0f, 1f),
            green = (color.green * factor).coerceIn(0f, 1f),
            blue = (color.blue * factor).coerceIn(0f, 1f),
        )
    }

    private fun lerp(from: Color, to: Color, fraction: Float): Color = Color(
        red = from.red + (to.red - from.red) * fraction,
        green = from.green + (to.green - from.green) * fraction,
        blue = from.blue + (to.blue - from.blue) * fraction,
    )

    private fun cacheName(url: String): String {
        var hash = -0x340d631b7bdddcdbL
        url.encodeToByteArray().forEach { byte ->
            hash = (hash xor (byte.toLong() and 0xff)) * 0x100000001b3L
        }
        return hash.toULong().toString(16).padStart(16, '0') + ".img"
    }

    private companion object {
        const val MAX_FILES = 320
    }
}

private fun ByteArray.toNSData(): NSData = memScoped {
    val buffer = allocArray<ByteVar>(size.coerceAtLeast(1))
    for (index in indices) buffer[index] = this@toNSData[index]
    NSData.create(bytes = buffer, length = size.toULong())
}

private fun NSData.toByteArray(): ByteArray? {
    val count = length.toInt()
    if (count <= 0) return ByteArray(0)
    val pointer: CPointer<ByteVar> = bytes?.reinterpret() ?: return null
    return ByteArray(count) { index -> pointer[index] }
}
