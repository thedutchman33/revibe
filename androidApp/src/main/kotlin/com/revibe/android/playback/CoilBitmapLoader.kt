package com.revibe.android.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.revibe.image.canonicalArtworkKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Media3 notification, lock-screen and Bluetooth artwork through the same Coil
 * cache as the UI. A 512 px decode is the right size for the notification and
 * avoids pulling a full-resolution cover into a bitmap that the system scales
 * down anyway.
 */
class CoilBitmapLoader(
    context: Context,
    private val imageLoader: ImageLoader,
    private val scope: CoroutineScope,
) : BitmapLoader {

    private val appContext = context.applicationContext

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            try {
                val url = uri.toString()
                val http = url.startsWith("https://", ignoreCase = true)
                val request = ImageRequest.Builder(appContext)
                    .data(if (http) url else uri)
                    .size(NOTIFICATION_SIZE_PX)
                    .allowHardware(false)
                    .apply {
                        if (http) {
                            val key = canonicalArtworkKey(url)
                            diskCacheKey(key)
                            memoryCacheKey("revibe-artwork:$key@$NOTIFICATION_SIZE_PX")
                        }
                    }
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
                val result = imageLoader.execute(request)
                val image = (result as? SuccessResult)?.image
                if (image == null) {
                    future.setException(IOException("Notification artwork could not be loaded"))
                } else {
                    future.set(image.toBitmap())
                }
            } catch (error: Exception) {
                future.setException(error)
            }
        }
        return future
    }

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch {
            val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
            if (bitmap == null) {
                future.setException(IOException("Embedded notification artwork could not be decoded"))
            } else {
                future.set(bitmap)
            }
        }
        return future
    }

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    private companion object {
        const val NOTIFICATION_SIZE_PX = 512
    }
}
