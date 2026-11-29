package com.revibe.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.model.Track
import com.revibe.model.formatDuration
import com.revibe.ui.MediaItem
import com.revibe.ui.Shelf
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

/** Compose-friendly collection helper for shared StateFlows. */
@Composable
fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateSafe() = collectAsState()

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = RevibeType.heading.copy(fontSize = 22.sp, lineHeight = 27.sp),
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        action?.invoke()
    }
}

@Composable
fun PlayCircle(
    playing: Boolean = false,
    onClick: () -> Unit,
    size: Dp = 52.dp,
    iconSize: Dp = 26.dp,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(RevibeColors.Accent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (playing) "Pause" else "Play",
            tint = RevibeColors.OnAccent,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun MediaShelf(
    shelf: Shelf,
    vm: com.revibe.ui.AppViewModel,
    onOpen: (MediaItem) -> Unit,
) {
    if (shelf.items.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SectionHeader(shelf.title, subtitle = shelf.subtitle)
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shelf.items, key = { it.id }) { item ->
                ShelfCard(item, vm, onOpen)
            }
        }
    }
}

@Composable
private fun ShelfCard(item: MediaItem, vm: com.revibe.ui.AppViewModel, onOpen: (MediaItem) -> Unit) {
    Column(
        Modifier
            .width(150.dp)
            .clickable { onOpen(item) },
    ) {
        RevibeArtworkFill(
            url = item.imageUrl,
            loader = vm.artworkLoader,
            modifier = Modifier.size(150.dp),
            cornerRadius = if (item.round) 75.dp else 6.dp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            item.title,
            style = RevibeType.title.copy(fontSize = 14.sp, lineHeight = 18.sp),
            color = RevibeColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            item.subtitle,
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun TrackRow(
    track: Track,
    vm: com.revibe.ui.AppViewModel,
    modifier: Modifier = Modifier,
    index: Int? = null,
    artwork: Boolean = true,
    playing: Boolean = false,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) {
            Text(
                if (playing) "▶" else index.toString(),
                style = RevibeType.caption,
                color = if (playing) RevibeColors.Accent else RevibeColors.TextTertiary,
                modifier = Modifier.width(24.dp),
            )
        } else if (artwork) {
            RevibeArtworkFill(
                track.artworkUrl,
                vm.artworkLoader,
                Modifier.size(48.dp),
                cornerRadius = 4.dp,
                placeholderSeed = track.title,
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = RevibeType.body.copy(fontWeight = FontWeight.Medium),
                color = if (playing) RevibeColors.Accent else RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(track.artist)
                    if (track.album.isNotBlank() && track.album != track.artist) {
                        append(" · ")
                        append(track.album)
                    }
                },
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (track.durationMs > 0) {
            Text(
                formatDuration(track.durationMs),
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        if (trailing != null) {
            trailing()
        } else {
            IconButton(onClick = { vm.addToPlaylistTrack = track }, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Rounded.PlaylistAdd,
                    contentDescription = "Add to playlist",
                    tint = RevibeColors.TextTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = { vm.toggleLike(track) }, modifier = Modifier.size(38.dp)) {
                Icon(
                    if (vm.isLiked(track.id)) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (vm.isLiked(track.id)) "Unlike" else "Like",
                    tint = if (vm.isLiked(track.id)) RevibeColors.Accent else RevibeColors.TextTertiary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) RevibeColors.Accent else RevibeColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            style = RevibeType.label,
            color = if (selected) RevibeColors.OnAccent else RevibeColors.TextPrimary,
        )
    }
}

@Composable
fun EmptyState(title: String, message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = RevibeColors.TextTertiary, modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = RevibeType.title, color = RevibeColors.TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(message, style = RevibeType.caption, color = RevibeColors.TextTertiary)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(RevibeColors.TextPrimary)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(actionLabel, style = RevibeType.label.copy(fontWeight = FontWeight.Bold), color = RevibeColors.Base)
            }
        }
    }
}
