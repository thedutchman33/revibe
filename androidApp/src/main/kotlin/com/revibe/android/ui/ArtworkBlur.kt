package com.revibe.android.ui

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

internal fun supportsNativeBlur(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private const val LEGACY_BLUR_EDGE_PX = 96
private val blurCache = LruCache<String, ImageBitmap>(6)
private val blurMutex = Mutex()

/**
 * The pre-Android-12 path. RenderEffect does not exist there, so the background
 * is reduced to at most 96 px, blurred with a separable box filter and cached by
 * stable artwork key. None of this runs in a draw callback.
 */
internal suspend fun softwareBlur(key: String, source: ImageBitmap, radius: Int): ImageBitmap? =
    withContext(Dispatchers.Default) {
        blurMutex.withLock {
            blurCache.get(key)?.let { return@withLock it }
            runCatching {
                val original = source.asAndroidBitmap()
                val software = if (original.config == Bitmap.Config.HARDWARE) {
                    original.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    original
                }
                val scale = LEGACY_BLUR_EDGE_PX.toFloat() / max(software.width, software.height)
                val width = (software.width * scale).roundToInt().coerceAtLeast(1)
                val height = (software.height * scale).roundToInt().coerceAtLeast(1)
                val small = Bitmap.createScaledBitmap(software, width, height, true)
                    .copy(Bitmap.Config.ARGB_8888, true)
                val pixels = IntArray(width * height)
                small.getPixels(pixels, 0, width, 0, 0, width, height)
                boxBlur(pixels, width, height, radius.coerceIn(1, 12))
                small.setPixels(pixels, 0, width, 0, 0, width, height)
                small.asImageBitmap().also { blurCache.put(key, it) }
            }.getOrNull()
        }
    }

private fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int) {
    val horizontal = IntArray(pixels.size)
    val vertical = IntArray(pixels.size)
    blurPass(pixels, horizontal, width, height, radius, horizontal = true)
    blurPass(horizontal, vertical, width, height, radius, horizontal = false)
    System.arraycopy(vertical, 0, pixels, 0, pixels.size)
}

private fun blurPass(
    input: IntArray,
    output: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val outer = if (horizontal) height else width
    val inner = if (horizontal) width else height
    for (line in 0 until outer) {
        var r = 0
        var g = 0
        var b = 0
        var samples = 0
        for (offset in -radius..radius) {
            val index = offset.coerceIn(0, inner - 1)
            val pixel = input[if (horizontal) line * width + index else index * width + line]
            r += (pixel shr 16) and 0xFF
            g += (pixel shr 8) and 0xFF
            b += pixel and 0xFF
            samples++
        }
        for (position in 0 until inner) {
            val outputIndex = if (horizontal) line * width + position else position * width + line
            output[outputIndex] = (0xFF shl 24) or ((r / samples) shl 16) or ((g / samples) shl 8) or (b / samples)
            val entering = (position + radius + 1).coerceAtMost(inner - 1)
            val leaving = (position - radius).coerceAtLeast(0)
            val enterPixel = input[if (horizontal) line * width + entering else entering * width + line]
            val leavePixel = input[if (horizontal) line * width + leaving else leaving * width + line]
            r += ((enterPixel shr 16) and 0xFF) - ((leavePixel shr 16) and 0xFF)
            g += ((enterPixel shr 8) and 0xFF) - ((leavePixel shr 8) and 0xFF)
            b += (enterPixel and 0xFF) - (leavePixel and 0xFF)
        }
    }
}
