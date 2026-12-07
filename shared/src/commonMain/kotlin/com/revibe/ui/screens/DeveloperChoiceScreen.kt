package com.revibe.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.model.Album
import com.revibe.model.AlbumDetail
import com.revibe.model.PlaylistTrackEntry
import com.revibe.platform.isoToMillis
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.EmptyState
import com.revibe.ui.components.IconAction
import com.revibe.ui.components.SkeletonBlock
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

/**
 * Public detail page for a published Developer's Choice playlist. It uses the
 * same header, controls, table and row layout as a library playlist while
 * playing through the existing queue and stream resolver.
 */
@Composable
fun DeveloperChoiceScreen(vm: AppViewModel) {
    val state by vm.playerState.collectAsState()
    val detail = vm.developerChoiceDetail

    when {
        vm.detailLoading && detail == null -> {
            Column(Modifier.fillMaxSize().padding(24.dp)) {
                SkeletonBlock(Modifier.size(200.dp))
                SkeletonBlock(Modifier.width(260.dp).height(26.dp))
                SkeletonBlock(Modifier.width(420.dp).height(14.dp))
            }
        }
        detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                title = "Playlist unavailable",
                message = vm.detailError ?: "This Developer's Choice playlist is no longer published.",
                action = "Back to home",
                onAction = vm::goBack,
            )
        }
        else -> {
            val tracks = detail.tracks
            val totalMs = tracks.sumOf { it.durationMs }
            val isCurrent = state.current != null && tracks.any { it.id == state.current?.id }
            val addedAt = remember(detail.publishedAt) {
                detail.publishedAt?.let { isoToMillis(it) } ?: 0L
            }
            val entries = remember(detail, addedAt) {
                tracks.mapIndexed { index, track ->
                    PlaylistTrackEntry(
                        track = track,
                        addedAt = addedAt,
                        entryId = "developer-choice:$index",
                        position = index + 1,
                    )
                }
            }
            val saved = vm.isPlaylistSaved(detail.title)
            val libraryEntry = remember(detail) {
                AlbumDetail(
                    album = Album(
                        id = "developer-choice:${detail.id}",
                        title = detail.title,
                        artist = "ReVibe",
                        artworkUrl = detail.artwork,
                        trackCount = detail.trackCount,
                        isPlaylist = true,
                    ),
                    tracks = tracks,
                )
            }
            var query by remember(detail.id) { mutableStateOf("") }
            var searchOpen by remember(detail.id) { mutableStateOf(false) }
            var sort by remember(detail.id) { mutableStateOf(DeveloperChoiceSort.ALBUM) }
            var sortOpen by remember(detail.id) { mutableStateOf(false) }
            var optionsOpen by remember(detail.id) { mutableStateOf(false) }

            val visible = remember(entries, query, sort) {
                val filtered = if (query.isBlank()) {
                    entries
                } else {
                    entries.filter {
                        it.track.title.contains(query, ignoreCase = true) ||
                            it.track.artist.contains(query, ignoreCase = true) ||
                            it.track.album.contains(query, ignoreCase = true)
                    }
                }
                when (sort) {
                    DeveloperChoiceSort.ALBUM -> filtered
                    DeveloperChoiceSort.TITLE -> filtered.sortedBy { it.track.title.lowercase() }
                    DeveloperChoiceSort.ARTIST -> filtered.sortedBy { it.track.artist.lowercase() }
                }
            }

            BoxWithConstraints(Modifier.fillMaxSize()) {
                val showAlbum = maxWidth >= 620.dp
                val showDate = maxWidth >= 660.dp
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                ) {
                    item("developer-choice-header") {
                        CollectionHeader(
                            kind = "Playlist",
                            title = detail.title,
                            creator = "ReVibe",
                            creatorInitial = "R",
                            meta = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}, ${formatCollectionDuration(totalMs)}",
                            coverUrl = detail.artwork,
                            coverSeed = detail.id,
                            playing = isCurrent && state.isPlaying,
                            onPlay = {
                                if (isCurrent) vm.togglePlayPause() else vm.playDeveloperChoice(detail.id)
                            },
                            onShuffle = {
                                val queue = tracks.shuffled()
                                if (queue.isNotEmpty()) vm.play(queue.first(), queue, detail.title)
                            },
                            actions = {
                                PlaylistActionIcon(
                                    if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    if (saved) "Remove from library" else "Save playlist",
                                ) {
                                    vm.toggleSavedPlaylist(libraryEntry)
                                }
                                Box {
                                    PlaylistActionIcon(Icons.Rounded.MoreHoriz, "More playlist options") {
                                        optionsOpen = true
                                    }
                                    DropdownMenu(
                                        expanded = optionsOpen,
                                        onDismissRequest = { optionsOpen = false },
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(RevibeColors.SurfaceRaised),
                                    ) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (saved) "Remove from library" else "Save playlist",
                                                    style = RevibeType.label,
                                                    color = RevibeColors.TextPrimary,
                                                )
                                            },
                                            onClick = {
                                                optionsOpen = false
                                                vm.toggleSavedPlaylist(libraryEntry)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    "Import to library",
                                                    style = RevibeType.label,
                                                    color = RevibeColors.TextPrimary,
                                                )
                                            },
                                            onClick = {
                                                optionsOpen = false
                                                vm.importYouTubePlaylist(libraryEntry)
                                            },
                                        )
                                    }
                                }
                            },
                            controls = {
                                IconAction(
                                    Icons.Rounded.Search,
                                    contentDescription = "Search in playlist",
                                    onClick = {
                                        searchOpen = !searchOpen
                                        if (!searchOpen) query = ""
                                    },
                                    size = 34.dp,
                                    iconSize = 20.dp,
                                    tint = if (searchOpen) RevibeColors.TextPrimary else RevibeColors.TextSecondary,
                                )
                                Box {
                                    Row(
                                        Modifier
                                            .clip(CircleShape)
                                            .clickable(onClick = { sortOpen = true })
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            sort.label,
                                            style = RevibeType.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                            color = RevibeColors.TextPrimary,
                                        )
                                        Icon(
                                            Icons.Rounded.Sort,
                                            contentDescription = null,
                                            tint = RevibeColors.TextPrimary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = sortOpen,
                                        onDismissRequest = { sortOpen = false },
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(RevibeColors.SurfaceRaised),
                                    ) {
                                        DeveloperChoiceSort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        option.label,
                                                        style = RevibeType.label,
                                                        color = if (option == sort) RevibeColors.Accent else RevibeColors.TextPrimary,
                                                    )
                                                },
                                                onClick = {
                                                    sort = option
                                                    sortOpen = false
                                                },
                                            )
                                        }
                                    }
                                }
                            },
                            pills = {
                                PlaylistPill(
                                    if (saved) "Saved" else "Save playlist",
                                    if (saved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                ) {
                                    vm.toggleSavedPlaylist(libraryEntry)
                                }
                                PlaylistPill("Import to library", Icons.Rounded.Add) {
                                    vm.importYouTubePlaylist(libraryEntry)
                                }
                            },
                        )
                    }
                    if (searchOpen) {
                        item("developer-choice-search") {
                            PlaylistSearchField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                            )
                        }
                    }
                    item("developer-choice-table-header") {
                        PlaylistTableHeader(showAlbum = showAlbum, showDate = showDate)
                    }
                    if (visible.isEmpty()) {
                        item("developer-choice-no-matches") {
                            Text(
                                "No songs match \"$query\" in this playlist.",
                                style = RevibeType.body,
                                color = RevibeColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                            )
                        }
                    } else {
                        itemsIndexed(visible, key = { _, entry -> entry.entryId }) { index, entry ->
                            val track = entry.track
                            val playing = state.current?.id == track.id
                            PlaylistTrackRow(
                                entry = entry,
                                index = index + 1,
                                showAlbum = showAlbum,
                                showDate = showDate,
                                isCurrent = playing,
                                isPlaying = playing && state.isPlaying,
                                liked = vm.isLiked(track.id),
                                onPlay = { vm.playDeveloperChoice(detail, track) },
                                onToggleLike = { vm.toggleLike(track) },
                                onAddToPlaylist = { vm.addToPlaylistTrack = track },
                                onAddToQueue = { vm.addToQueue(track) },
                                onPlayNext = { vm.playNext(track) },
                                onOpenArtist = { vm.openArtist(track.artistId) },
                                onOpenAlbum = { vm.navigateToAlbumId(track.albumId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class DeveloperChoiceSort(val label: String) {
    ALBUM("Album order"),
    TITLE("Title"),
    ARTIST("Artist"),
}
