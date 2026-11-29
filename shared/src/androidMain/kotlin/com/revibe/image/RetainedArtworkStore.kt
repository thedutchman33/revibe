package com.revibe.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.Image
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Keeps one copy of every cover that has loaded successfully.
 *
 * Coil's disk cache is an LRU and can be evicted; downloaded or recently played
 * content still needs a cover when the network is gone. Files are named from the
 * stable [canonicalArtworkKey], so a refreshed or resized URL resolves to the
 * cover that is already on disk. Writes happen off the request path: a broken
 * network or a full disk can never delay the image that is on screen.
 */
class RetainedArtworkStore(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val directory = File(context.filesDir, "artwork-retained")
    private val writeMutex = Mutex()

    fun existingFile(url: String?): File? {
        if (url.isNullOrBlank()) return null
        val file = fileFor(url)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    /**
     * Decodes a retained cover without touching the network. Used by loaders that
     * cannot go through Coil's fallback interceptor.
     */
    suspend fun image(url: String?): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = existingFile(url) ?: return@withContext null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth < MIN_RETAINED_PX || bounds.outHeight < MIN_RETAINED_PX) return@runCatching null
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }.getOrNull()
    }

    /** Fire-and-forget retention for an image that the caller already decoded. */
    fun capture(url: String?, image: Image) {
        if (url.isNullOrBlank() || !url.startsWith("https://", ignoreCase = true)) return
        if (image.width < MIN_RETAINED_PX || image.height < MIN_RETAINED_PX) return
        val key = canonicalArtworkKey(url)
        if (existingFile(url) != null) return
        // Coil owns the decoded image for the duration of the request; make a
        // software copy before handing it to a background writer.
        val bitmap = runCatching { image.toBitmap() }.getOrElse { error ->
            Log.w(TAG, "Retained artwork could not be converted", error)
            return
        }
        scope.launch(Dispatchers.IO) {
            val result = runCatching {
                writeMutex.withLock {
                    if (existingFile(url) != null) return@withLock
                    directory.mkdirs()
                    val destination = File(directory, fileName(key))
                    val temporary = File.createTempFile("artwork-", ".tmp", directory)
                    try {
                        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Bitmap.CompressFormat.WEBP_LOSSY
                        } else {
                            @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        }
                        temporary.outputStream().use { output ->
                            check(bitmap.compress(format, RETAINED_QUALITY, output)) {
                                "Could not encode retained artwork"
                            }
                        }
                        check(temporary.renameTo(destination)) { "Could not publish retained artwork" }
                    } finally {
                        temporary.delete()
                    }
                    prune()
                }
            }
            result.onFailure { error -> Log.w(TAG, "Retained artwork could not be written", error) }
        }
    }

    private fun fileFor(url: String): File = File(directory, fileName(canonicalArtworkKey(url)))

    private fun fileName(key: String): String = sha256(key) + ".webp"

    /** Keeps the retained covers bounded without touching the newest ones. */
    private fun prune() {
        val files = directory.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (files.size <= MAX_FILES && total <= MAX_BYTES) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (files.size <= MAX_FILES && total <= MAX_BYTES) return
            val length = file.length()
            if (file.delete()) total -= length
        }
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "RevibeArtwork"
        const val MIN_RETAINED_PX = 64
        const val RETAINED_QUALITY = 92
        const val MAX_FILES = 240
        const val MAX_BYTES = 64L * 1024 * 1024
    }
}
