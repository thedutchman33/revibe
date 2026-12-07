package com.revibe.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.library.RecentAlbums
import com.revibe.model.Album
import com.revibe.model.Artist
import com.revibe.model.Playlist
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.SpotifyBadge
import com.revibe.ui.screens.DeveloperChoiceEditorDialog
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

@Composable
fun LibraryScreen(vm: AppViewModel, onCreatePlaylist: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Your Library",
                style = RevibeType.heading.copy(fontSize = 28.sp),
                color = RevibeColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { vm.beginSpotifyAccountImport() }) {
                Icon(Icons.Rounded.FileDownload, contentDescription = "Import from Spotify", tint = RevibeColors.TextPrimary, modifier = Modifier.size(24.dp))
            }
            IconButton(onClick = onCreatePlaylist) {
                Icon(Icons.Rounded.Add, contentDescription = "Create playlist", tint = RevibeColors.TextPrimary, modifier = Modifier.size(28.dp))
            }
        }
        val tabs = listOf("All", "Playlists", "Albums", "Artists", "Pinned")
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(tabs) { label ->
                val index = tabs.indexOf(label)
                Chip(label, vm.libraryTab == index) { vm.selectLibraryTab(index) }
            }
        }
        // All shows one mixed list, most recently played first, without type headings.
        val allEntries = remember(
            vm.playlists,
            vm.likedAlbums,
            vm.followedArtists,
            vm.recentlyPlayedPlaylists,
            vm.recentHistory,
            vm.pinnedPlaylistIds,
        ) {
            val playedPlaylists = vm.recentlyPlayedPlaylists.associate { it.playlist.id to it.playedAt }
            val playedAlbums = RecentAlbums.from(vm.recentHistory).associate { it.album.id to it.playedAt }
            buildList {
                vm.playlists.forEach { playlist ->
                    add(LibraryEntry.PlaylistEntry(playlist, playedPlaylists[playlist.id] ?: playlist.createdAt))
                }
                vm.likedAlbums.forEach { album ->
                    add(LibraryEntry.AlbumEntry(album, playedAlbums[album.id] ?: 0L))
                }
                vm.followedArtists.forEach { artist ->
                    add(LibraryEntry.ArtistEntry(artist, 0L))
                }
            }.sortedWith(
                compareByDescending<LibraryEntry> {
                    it is LibraryEntry.PlaylistEntry && it.playlist.id in vm.pinnedPlaylistIds
                }.thenByDescending { it.sortAt },
            )
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = 10.dp)) {
            item { LikedSongsRow(vm) }
            when (vm.libraryTab) {
                2 -> AlbumSection(vm)
                3 -> ArtistSection(vm)
                4 -> PinnedSection(vm)
                1 -> PlaylistSection(vm, onCreatePlaylist)
                else -> {
                    items(allEntries, key = { it.key }) { entry ->
                        when (entry) {
                            is LibraryEntry.PlaylistEntry -> PlaylistRow(entry.playlist, vm)
                            is LibraryEntry.AlbumEntry -> AlbumRow(entry.album, vm)
                            is LibraryEntry.ArtistEntry -> ArtistLibraryRow(entry.artist, vm)
                        }
                    }
                    if (allEntries.isEmpty()) {
                        item {
                            EmptyState(
                                "Your library is empty",
                                "Create a playlist, save an album or follow an artist to see it here.",
                                actionLabel = "Create playlist",
                                onAction = onCreatePlaylist,
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** One row of the mixed All tab; [sortAt] is the latest play, or creation time for new items. */
private sealed interface LibraryEntry {
    val key: String
    val sortAt: Long

    data class PlaylistEntry(val playlist: Playlist, override val sortAt: Long) : LibraryEntry {
        override val key: String = "playlist:${playlist.id}"
    }

    data class AlbumEntry(val album: Album, override val sortAt: Long) : LibraryEntry {
        override val key: String = "album:${album.id}"
    }

    data class ArtistEntry(val artist: Artist, override val sortAt: Long) : LibraryEntry {
        override val key: String = "artist:${artist.id}"
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.PlaylistSection(
    vm: AppViewModel,
    onCreatePlaylist: () -> Unit,
    withHeader: Boolean = true,
) {
    if (vm.playlists.isEmpty()) {
        if (!withHeader) return
        item {
            EmptyState(
                "Create your first playlist",
                "Playlists collect the songs you want to hear again.",
                actionLabel = "Create playlist",
                onAction = onCreatePlaylist,
            )
        }
        return
    }
    val (pinned, others) = vm.playlists.partition { it.id in vm.pinnedPlaylistIds }
    items(pinned, key = { it.id }) { playlist ->
        PlaylistRow(playlist, vm)
    }
    if (others.isNotEmpty()) {
        if (withHeader) item { LibrarySectionHeader("Playlists") }
        items(others, key = { it.id }) { playlist ->
            PlaylistRow(playlist, vm)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.PinnedSection(vm: AppViewModel) {
    val pinned = vm.playlists.filter { it.id in vm.pinnedPlaylistIds }
    if (pinned.isEmpty()) {
        item {
            EmptyState(
                "No pinned playlists",
                "Tap the pin on any playlist to keep it here.",
            )
        }
        return
    }
    items(pinned, key = { it.id }) { playlist ->
        PlaylistRow(playlist, vm)
    }
}

@Composable
private fun PlaylistRow(playlist: Playlist, vm: AppViewModel) {
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var publishDialog by remember { mutableStateOf(false) }
    val publication = vm.developerChoicePublicationFor(playlist.id)
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { vm.openPlaylist(playlist.id) },
                    onLongClick = { menuOpen = true },
                )
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaylistArtwork(
                playlist = playlist,
                vm = vm,
                modifier = Modifier.size(56.dp),
                cornerRadius = 5.dp,
            )
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(playlist.name, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (playlist.sourcePlatform == "spotify") {
                        SpotifyBadge(size = 11.dp)
                        Text("·", style = RevibeType.caption, color = RevibeColors.TextTertiary)
                    }
                    Text(
                        buildString {
                            append("Playlist · ${playlist.trackCount} ${if (playlist.trackCount == 1) "song" else "songs"}")
                            if (publication != null) append(" · Developer's Choice")
                        },
                        style = RevibeType.caption,
                        color = if (publication != null) RevibeColors.Accent else RevibeColors.TextTertiary,
                    )
                }
            }
            val pinned = playlist.id in vm.pinnedPlaylistIds
            IconButton(onClick = { vm.togglePlaylistPin(playlist.id) }) {
                Icon(
                    Icons.Rounded.PushPin,
                    contentDescription = if (pinned) "Unpin playlist" else "Pin playlist",
                    tint = if (pinned) RevibeColors.Accent else RevibeColors.TextTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // Long-press opens the row's actions; tapping it opens the playlist.
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.background(RevibeColors.SurfaceRaised),
        ) {
            if (vm.isAdmin) {
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = null,
                                tint = RevibeColors.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                if (publication != null) "Edit Developer's Choice" else "Publish to Developer's Choice",
                                style = RevibeType.body,
                                color = RevibeColors.TextPrimary,
                            )
                        }
                    },
                    onClick = {
                        menuOpen = false
                        publishDialog = true
                    },
                )
            }
            DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = null,
                            tint = RevibeColors.Danger,
                            modifier = Modifier.size(18.dp),
                        )
                        Text("Delete playlist", style = RevibeType.body, color = RevibeColors.Danger)
                    }
                },
                onClick = {
                    menuOpen = false
                    confirmDelete = true
                },
            )
        }
    }
    if (publishDialog) {
        DeveloperChoiceEditorDialog(
            vm = vm,
            playlist = playlist,
            publication = publication,
            onDismiss = { publishDialog = false },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = RevibeColors.SurfaceRaised,
            title = { Text("Delete \"${playlist.name}\"?", color = RevibeColors.TextPrimary) },
            text = {
                Text(
                    "This removes the playlist from your library. The music itself is not deleted.",
                    color = RevibeColors.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        vm.deletePlaylist(playlist.id)
                    },
                ) { Text("Delete", color = RevibeColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = RevibeColors.TextSecondary) }
            },
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.AlbumSection(
    vm: AppViewModel,
    withHeader: Boolean = true,
) {
    if (vm.likedAlbums.isEmpty()) {
        if (withHeader) item { EmptyState("No saved albums", "Tap the heart on any album to keep it here.") }
        return
    }
    if (withHeader) item { LibrarySectionHeader("Albums") }
    items(vm.likedAlbums, key = { it.id }) { album ->
        AlbumRow(album, vm)
    }
}

@Composable
private fun AlbumRow(album: Album, vm: AppViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.openAlbum(album) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(album.artworkUrl, vm.artworkLoader, Modifier.size(56.dp), cornerRadius = 5.dp, placeholderSeed = album.id)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(album.title, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${album.artist} · Album",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 1,
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.ArtistSection(
    vm: AppViewModel,
    withHeader: Boolean = true,
) {
    if (vm.followedArtists.isEmpty()) {
        if (withHeader) item { EmptyState("No followed artists", "Follow an artist to see new releases here.") }
        return
    }
    if (withHeader) item { LibrarySectionHeader("Artists") }
    items(vm.followedArtists, key = { it.id }) { artist ->
        ArtistLibraryRow(artist, vm)
    }
}

@Composable
private fun LibrarySectionHeader(title: String) {
    Text(
        title,
        style = RevibeType.heading.copy(fontSize = 19.sp),
        color = RevibeColors.TextPrimary,
        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp),
    )
}

@Composable
private fun LikedSongsRow(vm: AppViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.openLiked() }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF7B5CFF), Color(0xFFB9C7FF)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Liked Songs", style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
            Text(
                "Playlist · ${vm.likedTracks.size} ${if (vm.likedTracks.size == 1) "song" else "songs"}",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
    }
}

@Composable
private fun ArtistLibraryRow(artist: Artist, vm: AppViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.openArtist(artist.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(artist.imageUrl, vm.artworkLoader, Modifier.size(56.dp), circular = true)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(artist.name, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary)
            Text("Artist", style = RevibeType.caption, color = RevibeColors.TextTertiary)
        }
    }
}

@Composable
fun LocalScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DetailTopBar("Local files") { vm.goBack() }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("On this device", style = RevibeType.title, color = RevibeColors.TextPrimary)
                Text(
                    "${vm.localTracks.size} audio files found by Android MediaStore",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
            IconButton(onClick = { vm.scanLocal() }, enabled = !vm.scanning) {
                if (vm.scanning) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = RevibeColors.Accent, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Scan local files", tint = RevibeColors.TextPrimary)
                }
            }
        }
        if (vm.scanning) {
            val (scanned, total) = vm.scanProgress
            LinearProgress(if (total > 0) scanned.toFloat() / total else 0f)
        }
        vm.scanReport?.let { report ->
            Text(
                "Added ${report.added} · Updated ${report.updated} · Removed ${report.removed}",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (vm.localTracks.isEmpty()) {
            EmptyState(
                "No local music yet",
                "Grant audio permission and ReVibe will index the music already on your phone.",
                actionLabel = "Scan now",
                onAction = { vm.scanLocal() },
            )
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                itemsIndexed(vm.localTracks, key = { _, track -> track.id }) { _, track ->
                    TrackRow(
                        track,
                        vm,
                        onClick = { vm.play(track, vm.localTracks, "Local files") },
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
fun DetailTopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = RevibeColors.TextPrimary)
        }
        Text(
            title,
            style = RevibeType.title,
            color = RevibeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun LinearProgress(fraction: Float = 0f) {
    Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.12f))) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(2.dp)
                .background(RevibeColors.Accent),
        )
    }
}
