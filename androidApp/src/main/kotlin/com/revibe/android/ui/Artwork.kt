package com.revibe.android.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.revibe.image.ArtworkLoader
import com.revibe.image.canonicalArtworkKey
import com.revibe.image.highResolutionArtworkUrl
import com.revibe.model.Playlist
import com.revibe.ui.AppViewModel
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import java.io.File

/**
 * One request shape for every Android artwork surface.
 *
 * The display URL is promoted to a high-resolution rendition, while the disk key
 * is the stable [canonicalArtworkKey]. That way a refreshed signature or a
 * differently sized URL still resolves the cover already in the cache. Sizes are
 * explicit for the player, background and notification; card requests leave the
 * size to Coil so the decoded bitmap matches the measured layout.
 */
fun artworkImageRequest(
    context: Context,
    url: String?,
    maxSizePx: Int? = null,
): ImageRequest? {
    if (url.isNullOrBlank()) return null
    val displayUrl = highResolutionArtworkUrl(url.trim())
    val data: Any = if (displayUrl.startsWith("/")) File(displayUrl) else displayUrl
    val canonical = canonicalArtworkKey(displayUrl)
    return ImageRequest.Builder(context.applicationContext)
        .data(data)
        .apply {
            if (displayUrl.startsWith("http", ignoreCase = true)) {
                diskCacheKey(canonical)
                if (maxSizePx != null) memoryCacheKey("revibe-artwork:$canonical@$maxSizePx")
            }
            if (maxSizePx != null) size(maxSizePx)
        }
        // Palette extraction and retained covers need software pixels.
        .allowHardware(false)
        .crossfade(180)
        .build()
}

/**
 * Card/row artwork. A new URL gets a fresh composition, so the previous track's
 * cover can never be painted while the next one is loading.
 */
/**
 * The same playlist cover used by the playlist detail hero: a selected custom
 * cover, else a four-cover mosaic, else the playlist's single fallback cover.
 * Every playlist surface uses this so editing a cover updates all of them.
 */
@Composable
fun PlaylistArtwork(
    playlist: Playlist,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    maxSizePx: Int? = null,
    fallbackCovers: List<String> = emptyList(),
) {
    val customCover = playlist.coverUrl?.takeIf { it.isNotBlank() }
    val covers = if (customCover == null) {
        fallbackCovers.ifEmpty { vm.playlistCollageArtworks[playlist.id].orEmpty() }
    } else {
        emptyList()
    }

    if (customCover == null && covers.size >= 4) {
        val images = covers.take(4)
        Column(
            modifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(RevibeColors.Surface),
        ) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                PlaylistMosaicTile(images[0], vm, Modifier.weight(1f).fillMaxHeight())
                Spacer(Modifier.width(2.dp))
                PlaylistMosaicTile(images[1], vm, Modifier.weight(1f).fillMaxHeight())
            }
            Spacer(Modifier.height(2.dp))
            Row(Modifier.weight(1f).fillMaxWidth()) {
                PlaylistMosaicTile(images[2], vm, Modifier.weight(1f).fillMaxHeight())
                Spacer(Modifier.width(2.dp))
                PlaylistMosaicTile(images[3], vm, Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        RevibeArtworkFill(
            url = customCover ?: playlist.artworkUrl ?: covers.firstOrNull(),
            loader = vm.artworkLoader,
            modifier = modifier,
            cornerRadius = cornerRadius,
            placeholderSeed = playlist.name,
            maxSizePx = maxSizePx,
        )
    }
}

@Composable
private fun PlaylistMosaicTile(url: String, vm: AppViewModel, modifier: Modifier) {
    RevibeArtworkFill(
        url = url,
        loader = vm.artworkLoader,
        modifier = modifier,
        cornerRadius = 0.dp,
        maxSizePx = 600,
    )
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun RevibeArtworkFill(
    url: String?,
    loader: ArtworkLoader,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    circular: Boolean = false,
    placeholderSeed: String? = null,
    maxSizePx: Int? = null,
) {
    val context = LocalContext.current
    val request = remember(url, maxSizePx) { artworkImageRequest(context, url, maxSizePx) }
    var loaded by remember(url) { mutableStateOf(false) }
    val shape = if (circular) CircleShape else RoundedCornerShape(cornerRadius)

    Box(
        modifier
            .clip(shape)
            .background(placeholderGradient(url ?: placeholderSeed)),
        contentAlignment = Alignment.Center,
    ) {
        if (request != null) {
            key(url, maxSizePx) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                    onSuccess = { loaded = true },
                    onError = { loaded = false },
                )
            }
        }
        if (!loaded) {
            if (!placeholderSeed.isNullOrBlank()) {
                Text(
                    placeholderSeed.trim().take(1).uppercase(),
                    style = RevibeType.heading.copy(fontSize = 26.sp),
                    color = Color.White.copy(alpha = 0.65f),
                )
            } else {
                Icon(
                    Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.3f),
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}

/**
 * Full-bleed blurred cover used by the expanded player, lyrics and mini-player.
 *
 * API 31+ uses the platform RenderEffect through Compose's blur modifier. Older
 * versions get a small software-blurred bitmap (max 96 px on the long edge)
 * produced off the main thread and cached, because Compose's blur modifier is a
 * no-op there.
 */
@Composable
fun RevibeArtworkBackground(
    url: String?,
    loader: ArtworkLoader,
    modifier: Modifier = Modifier,
    placeholderSeed: String? = null,
    scrimStart: Color = Color.Black.copy(alpha = 0.30f),
    scrimMiddle: Color = Color.Black.copy(alpha = 0.45f),
    scrimEnd: Color = RevibeColors.Base.copy(alpha = 0.94f),
    blurRadius: Dp = 36.dp,
) {
    val native = remember { supportsNativeBlur() }
    val canonical = remember(url) { url?.let(::canonicalArtworkKey) }
    var image by remember(url) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(url, native) {
        image = null
        if (url.isNullOrBlank()) return@LaunchedEffect
        val loaded = loader.load(url, if (native) 512 else 192)?.image ?: return@LaunchedEffect
        image = if (native) loaded else softwareBlur(canonical ?: url, loaded, radius = 18)
    }

    Box(modifier.background(placeholderGradient(url ?: placeholderSeed))) {
        image?.let { bitmap ->
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .then(if (native) Modifier.blur(blurRadius) else Modifier),
            )
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to scrimStart,
                    0.45f to scrimMiddle,
                    1f to scrimEnd,
                ),
            ),
        )
    }
}

internal fun placeholderGradient(key: String?): Brush {
    val hash = (key ?: "revibe").hashCode()
    val hue = (hash and 0xFF) / 255f
    val start = Color.hsv((hue * 360f), 0.35f, 0.35f)
    val end = Color.hsv(((hue * 360f + 40f) % 360f), 0.4f, 0.16f)
    return Brush.verticalGradient(listOf(start, end))
}
