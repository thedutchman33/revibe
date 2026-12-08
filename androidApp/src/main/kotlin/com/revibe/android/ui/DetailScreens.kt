package com.revibe.android.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.revibe.account.AccountState
import com.revibe.analytics.AnalyticsSources
import com.revibe.model.Album
import com.revibe.model.PlaylistTrackEntry
import com.revibe.model.Track
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.SpotifyBadge
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AlbumScreen(vm: AppViewModel) {
    val detail = vm.albumDetail
    val player by vm.playerState.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var selectedTrack by remember { mutableStateOf<Track?>(null) }

    Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
        DetailBackdrop(detail?.album?.artworkUrl, detail?.album?.title, vm)
        when {
            vm.detailLoading -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(
                    onBack = vm::goBack,
                    menuOpen = false,
                    onMenuOpen = {},
                    onMenuDismiss = {},
                    menu = {},
                )
                LoadingPane()
            }
            detail == null -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(
                    onBack = vm::goBack,
                    menuOpen = false,
                    onMenuOpen = {},
                    onMenuDismiss = {},
                    menu = {},
                )
                EmptyState("Album unavailable", vm.detailError ?: "Could not load this album.", "Retry", { vm.refreshHome() })
            }
            else -> {
                val liked = if (detail.album.isPlaylist) {
                    vm.isPlaylistSaved(detail.album.title)
                } else {
                    vm.isAlbumLiked(detail.album.id)
                }
                val metaLabel = if (detail.album.isPlaylist) "Playlist" else "Album"
                val isCurrentAlbum = vm.playingAlbumId == detail.album.id && player.current != null
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 36.dp),
                ) {
                    item("album-top-bar") {
                        DetailTopBarOverlay(
                            onBack = vm::goBack,
                            menuOpen = menuOpen,
                            onMenuOpen = { menuOpen = true },
                            onMenuDismiss = { menuOpen = false },
                            menu = {
                                if (detail.album.artistId != null) {
                                    DropdownMenuItem(
                                        text = { MenuText("Go to artist") },
                                        onClick = {
                                            menuOpen = false
                                            vm.openArtist(detail.album.artistId)
                                        },
                                    )
                                }
                            },
                        )
                    }
                    item("album-hero") {
                        DetailHero(
                            title = detail.album.title,
                            creator = detail.album.artist,
                            creatorInitial = detail.album.artist.take(1).uppercase(),
                            meta = buildString {
                                append(metaLabel)
                                detail.album.year?.let { append(" · ").append(it) }
                                append(" · ${detail.tracks.size} ${if (detail.tracks.size == 1) "song" else "songs"}")
                            },
                            cover = {
                                RevibeArtworkFill(
                                    detail.album.artworkUrl,
                                    vm.artworkLoader,
                                    Modifier.fillMaxSize(),
                                    cornerRadius = 8.dp,
                                    placeholderSeed = detail.album.title,
                                    maxSizePx = 1200,
                                )
                            },
                            onCreatorClick = { vm.openArtist(detail.album.artistId) },
                            actions = {
                                ActionIcon(
                                    if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    if (liked) "Remove from library" else "Save to library",
                                    if (liked) RevibeColors.Accent else RevibeColors.TextPrimary,
                                ) {
                                    if (detail.album.isPlaylist) vm.toggleSavedPlaylist(detail) else vm.toggleLikedAlbum(detail.album)
                                }
                                ActionIcon(Icons.Rounded.Shuffle, "Shuffle") { vm.playAlbum(detail, shuffled = true) }
                                PlayCircle(
                                    playing = isCurrentAlbum && player.isPlaying,
                                    onClick = {
                                        if (isCurrentAlbum) vm.togglePlayPause() else vm.playAlbum(detail)
                                    },
                                    size = 56.dp,
                                    iconSize = 28.dp,
                                )
                            },
                        )
                    }
                    itemsIndexed(detail.tracks, key = { _, track -> track.id }) { _, track ->
                        DetailSongRow(
                            track = track,
                            vm = vm,
                            playing = player.current?.id == track.id,
                            onPlay = {
                                vm.play(track, detail.tracks, detail.album.title, albumId = detail.album.id)
                            },
                            onMenu = { selectedTrack = track },
                        )
                    }
                }
            }
        }
    }

    selectedTrack?.let { track ->
        SongOptionsDialog(
            track = track,
            vm = vm,
            onDismiss = { selectedTrack = null },
        )
    }
}

@Composable
fun ArtistScreen(vm: AppViewModel) {
    val detail = vm.artistDetail
    val player by vm.playerState.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var selectedTrack by remember { mutableStateOf<Track?>(null) }

    Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
        DetailBackdrop(detail?.artist?.imageUrl, detail?.artist?.name, vm)
        when {
            vm.detailLoading -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(vm::goBack, false, {}, {}, {})
                LoadingPane()
            }
            detail == null -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(vm::goBack, false, {}, {}, {})
                EmptyState("Artist unavailable", vm.detailError ?: "Could not load this artist.", "Retry", { vm.refreshHome() })
            }
            else -> {
                val followed = vm.isArtistFollowed(detail.artist.id)
                val isCurrentArtist = vm.playingAlbumId == null &&
                    vm.playingPlaylistId == null &&
                    player.contextName == detail.artist.name &&
                    player.current != null
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 36.dp),
                ) {
                    item("artist-top-bar") {
                        DetailTopBarOverlay(
                            onBack = vm::goBack,
                            menuOpen = menuOpen,
                            onMenuOpen = { menuOpen = true },
                            onMenuDismiss = { menuOpen = false },
                            menu = {
                                DropdownMenuItem(
                                    text = { MenuText(if (followed) "Unfollow artist" else "Follow artist", if (followed) Icons.Rounded.Check else Icons.Rounded.Add) },
                                    onClick = {
                                        menuOpen = false
                                        vm.toggleFollowArtist(detail.artist)
                                    },
                                )
                            },
                        )
                    }
                    item("artist-hero") {
                        DetailHero(
                            title = detail.artist.name,
                            creator = "Artist",
                            creatorInitial = "A",
                            meta = buildString {
                                append("Artist")
                                if (detail.albums.isNotEmpty()) {
                                    append(" · ${detail.albums.size} ${if (detail.albums.size == 1) "release" else "releases"}")
                                }
                                if (detail.topTracks.isNotEmpty()) append(" · ${detail.topTracks.size} popular songs")
                            },
                            cover = {
                                RevibeArtworkFill(
                                    detail.artist.imageUrl,
                                    vm.artworkLoader,
                                    Modifier.fillMaxSize(),
                                    circular = true,
                                    placeholderSeed = detail.artist.name,
                                    maxSizePx = 1200,
                                )
                            },
                            actions = {
                                ActionIcon(Icons.Rounded.Shuffle, "Shuffle") {
                                    if (detail.topTracks.isNotEmpty()) vm.playArtistTop(detail.topTracks, detail.artist.name, shuffled = true)
                                }
                                PlayCircle(
                                    playing = isCurrentArtist && player.isPlaying,
                                    onClick = {
                                        if (isCurrentArtist) {
                                            vm.togglePlayPause()
                                        } else if (detail.topTracks.isNotEmpty()) {
                                            vm.playArtistTop(detail.topTracks, detail.artist.name)
                                        }
                                    },
                                    size = 56.dp,
                                    iconSize = 28.dp,
                                )
                            },
                            pills = {
                                PlaylistPill(
                                    if (followed) Icons.Rounded.Check else Icons.Rounded.Add,
                                    if (followed) "Following" else "Follow",
                                ) {
                                    vm.toggleFollowArtist(detail.artist)
                                }
                            },
                        )
                    }
                    if (!detail.bio.isNullOrBlank()) {
                        item("artist-bio") {
                            Text(
                                detail.bio.orEmpty(),
                                style = RevibeType.caption,
                                color = RevibeColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        }
                    }
                    item("artist-popular") { SectionHeader("Popular") }
                    itemsIndexed(detail.topTracks.take(10), key = { _, track -> track.id }) { _, track ->
                        DetailSongRow(
                            track = track,
                            vm = vm,
                            playing = player.current?.id == track.id,
                            onPlay = {
                                vm.play(
                                    track,
                                    detail.topTracks,
                                    detail.artist.name,
                                    source = AnalyticsSources.ARTIST,
                                )
                            },
                            onMenu = { selectedTrack = track },
                        )
                    }
                    if (detail.albums.isNotEmpty()) {
                        item("artist-discography") {
                            SectionHeader("Discography")
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(detail.albums, key = { it.id }) { album ->
                                    AlbumCard(album, vm)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedTrack?.let { track ->
        SongOptionsDialog(
            track = track,
            vm = vm,
            onDismiss = { selectedTrack = null },
        )
    }
}

@Composable
private fun AlbumCard(album: Album, vm: AppViewModel) {
    Column(Modifier.width(140.dp).clickable { vm.openAlbum(album) }) {
        RevibeArtworkFill(album.artworkUrl, vm.artworkLoader, Modifier.size(140.dp), cornerRadius = 6.dp)
        Spacer(Modifier.height(6.dp))
        Text(
            album.title,
            style = RevibeType.label.copy(fontWeight = FontWeight.SemiBold),
            color = RevibeColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (album.isPlaylist) "Playlist" else "Album",
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
        )
    }
}

private enum class PlaylistSort(val label: String) {
    CUSTOM("Custom order"),
    TITLE("Title"),
    ARTIST("Artist"),
    RECENT("Recently added"),
}

@Composable
fun PlaylistScreen(vm: AppViewModel) {
    val detail = vm.playlistDetail
    val player by vm.playerState.collectAsState()
    val account by vm.accountState.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var selectedEntry by remember { mutableStateOf<PlaylistTrackEntry?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(PlaylistSort.CUSTOM) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var showCoverSheet by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coverScope = rememberCoroutineScope()
    val detailPlaylist = detail?.playlist
    var nameDraft by remember(detailPlaylist?.name) { mutableStateOf(detailPlaylist?.name.orEmpty()) }
    var descriptionDraft by remember(detailPlaylist?.description) { mutableStateOf(detailPlaylist?.description.orEmpty()) }

    val creator = (account as? AccountState.SignedIn)?.let { signed ->
        signed.user.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: signed.user.email.substringBefore('@')
    } ?: "You"

    val entries = remember(detail) {
        detail?.entries?.ifEmpty {
            detail.tracks.map { track -> PlaylistTrackEntry(track = track, addedAt = 0L, entryId = track.id) }
        }.orEmpty()
    }
    val covers = remember(entries) {
        entries.mapNotNull { it.track.artworkUrl ?: it.track.localPath }.distinct()
    }
    val customCover = detailPlaylist?.coverUrl
    val fallbackCover = customCover ?: detailPlaylist?.artworkUrl ?: covers.firstOrNull()
    val totalMs = entries.sumOf { it.track.durationMs }
    val rowHeightPx = with(LocalDensity.current) { 66.dp.toPx() }
    var editEntries by remember(detail?.playlist?.id) { mutableStateOf(entries) }
    var draggingEntryId by remember { mutableStateOf<String?>(null) }
    var draggingOriginalIndex by remember { mutableStateOf(-1) }
    var dragOffset by remember { mutableStateOf(0f) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val playlistId = detail?.playlist?.id
        if (uri != null && playlistId != null) {
            coverScope.launch {
                val path = withContext(Dispatchers.IO) { copyPlaylistCover(context, uri, playlistId) }
                if (path == null) {
                    vm.showToast("Could not read that image")
                } else {
                    vm.setPlaylistCover(playlistId, path)
                    showCoverSheet = false
                }
            }
        }
    }

    LaunchedEffect(entries, editing) {
        if (draggingEntryId == null) editEntries = entries
    }

    BackHandler(enabled = editing) {
        editing = false
        draggingEntryId = null
        draggingOriginalIndex = -1
        dragOffset = 0f
    }

    Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
        DetailBackdrop(fallbackCover, detailPlaylist?.name, vm)
        when {
            vm.detailLoading -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(vm::goBack, false, {}, {}, {})
                LoadingPane()
            }
            detail == null -> Column(Modifier.fillMaxSize()) {
                DetailTopBarOverlay(vm::goBack, false, {}, {}, {})
                EmptyState("Playlist unavailable", vm.detailError ?: "Could not load this playlist.", "Go back", vm::goBack)
            }
            else -> {
                val visible = remember(entries, query, sort, editing) {
                    if (editing) {
                        entries
                    } else {
                        entries
                            .filter { entry ->
                                query.isBlank() || listOf(entry.track.title, entry.track.artist, entry.track.album)
                                    .any { it.contains(query, ignoreCase = true) }
                            }
                            .let { list ->
                                when (sort) {
                                    PlaylistSort.CUSTOM -> list
                                    PlaylistSort.TITLE -> list.sortedBy { it.track.title.lowercase() }
                                    PlaylistSort.ARTIST -> list.sortedBy { it.track.artist.lowercase() }
                                    PlaylistSort.RECENT -> list.sortedByDescending { it.addedAt }
                                                            }
                        }
                    }
                }
                val displayed = if (editing) editEntries else visible
                val isCurrentPlaylist = vm.playingPlaylistId == detail.playlist.id && player.current != null
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 36.dp),
                ) {
                    item("playlist-top-bar") {
                        DetailTopBarOverlay(
                            onBack = vm::goBack,
                            menuOpen = menuOpen,
                            onMenuOpen = { menuOpen = true },
                            onMenuDismiss = { menuOpen = false },
                            menu = {
                                plMenuItems(
                                    editing = editing,
                                    onAddSongs = {
                                        menuOpen = false
                                        vm.openAddToPlaylist(detail.playlist.id)
                                    },
                                    onEdit = {
                                        menuOpen = false
                                        if (!editing) editEntries = entries
                                        editing = !editing
                                    },
                                    onCover = {
                                        menuOpen = false
                                        showCoverSheet = true
                                    },
                                    onDetails = {
                                        menuOpen = false
                                        nameDraft = detail.playlist.name
                                        descriptionDraft = detail.playlist.description
                                        showDetails = true
                                    },
                                    onSearch = {
                                        menuOpen = false
                                        searching = true
                                    },
                                    onSort = {
                                        menuOpen = false
                                        sortMenu = true
                                    },
                                    onDelete = {
                                        menuOpen = false
                                        confirmDelete = true
                                    },
                                )
                            },
                        )
                    }
                    if (searching) {
                        item("playlist-search") {
                            PlaylistSearchBar(
                                query = query,
                                onQueryChange = { query = it },
                                onClose = {
                                    searching = false
                                    query = ""
                                },
                            )
                        }
                    }
                    item("playlist-hero") {
                        DetailHero(
                            title = detail.playlist.name,
                            creator = creator,
                            creatorInitial = creator.take(1).uppercase(),
                            spotify = detail.playlist.sourcePlatform == "spotify",
                            meta = buildString {
                                append("Playlist")
                                val withDuration = entries.count { it.track.durationMs > 0 }
                                if (totalMs > 0 && withDuration * 2 >= entries.size) {
                                    append(" · ").append(formatTotalDuration(totalMs))
                                }
                                append(" · ${entries.size} ${if (entries.size == 1) "song" else "songs"}")
                            },
                            cover = {
                                Box(Modifier.fillMaxSize()) {
                                    PlaylistArtwork(
                                        playlist = detail.playlist,
                                        vm = vm,
                                        modifier = Modifier.fillMaxSize(),
                                        cornerRadius = 8.dp,
                                        maxSizePx = 1200,
                                        fallbackCovers = covers,
                                    )
                                    if (!editing) {
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(8.dp)
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.58f))
                                                .clickable { showCoverSheet = true },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                Icons.Rounded.Edit,
                                                contentDescription = "Change playlist cover",
                                                tint = Color.White,
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }
                            },
                            actions = {
                                ActionIcon(Icons.Rounded.Shuffle, "Shuffle") {
                                    if (entries.isNotEmpty()) vm.playPlaylist(detail, shuffled = true)
                                }
                                PlayCircle(
                                    playing = isCurrentPlaylist && player.isPlaying,
                                    onClick = {
                                        if (isCurrentPlaylist) {
                                            vm.togglePlayPause()
                                        } else if (entries.isNotEmpty()) {
                                            vm.playPlaylist(detail)
                                        }
                                    },
                                    size = 56.dp,
                                    iconSize = 28.dp,
                                )
                            },
                            pills = {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlaylistPill(Icons.Rounded.Add, "Add") {
                                        vm.openAddToPlaylist(detail.playlist.id)
                                    }
                                    PlaylistPill(if (editing) Icons.Rounded.Check else Icons.Rounded.Edit, if (editing) "Done" else "Edit") {
                                        if (!editing) editEntries = entries
                                        editing = !editing
                                    }
                                    PlaylistPill(
                                        Icons.Rounded.Edit,
                                        "Name and details",
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        nameDraft = detail.playlist.name
                                        descriptionDraft = detail.playlist.description
                                        showDetails = true
                                    }
                                }
                            },
                        )
                    }

                    if (entries.isEmpty()) {
                        item("playlist-empty") {
                            EmptyState(
                                "This playlist is empty",
                                "Search for songs and add them right here.",
                                actionLabel = "Add songs",
                                onAction = { vm.openAddToPlaylist(detail.playlist.id) },
                            )
                        }
                    } else {
                        itemsIndexed(displayed, key = { _, entry -> entry.entryId }) { _, entry ->
                            val dragging = draggingEntryId == entry.entryId
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .zIndex(if (dragging) 1f else 0f)
                                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                                    .background(if (dragging) RevibeColors.SurfaceRaised else Color.Transparent),
                            ) {
                                DetailSongRow(
                                    track = entry.track,
                                    vm = vm,
                                    playing = player.current?.id == entry.track.id,
                                    editing = editing,
                                    dragging = dragging,
                                    dragHandle = if (editing) {
                                        {
                                            DragHandle(
                                                dragging = dragging,
                                                onDragStart = {
                                                    draggingEntryId = entry.entryId
                                                    draggingOriginalIndex = editEntries.indexOfFirst { it.entryId == entry.entryId }
                                                    dragOffset = 0f
                                                },
                                                onDrag = { delta ->
                                                    val id = draggingEntryId ?: return@DragHandle
                                                    dragOffset += delta
                                                    val current = editEntries.indexOfFirst { it.entryId == id }
                                                    if (current < 0) return@DragHandle
                                                    if (dragOffset > rowHeightPx / 2f && current < editEntries.lastIndex) {
                                                        editEntries = editEntries.toMutableList().apply {
                                                            add(current + 1, removeAt(current))
                                                        }
                                                        dragOffset -= rowHeightPx
                                                    } else if (dragOffset < -rowHeightPx / 2f && current > 0) {
                                                        editEntries = editEntries.toMutableList().apply {
                                                            add(current - 1, removeAt(current))
                                                        }
                                                        dragOffset += rowHeightPx
                                                    }
                                                },
                                                onDragEnd = {
                                                    val id = draggingEntryId
                                                    val from = draggingOriginalIndex
                                                    val to = if (id == null) -1 else editEntries.indexOfFirst { it.entryId == id }
                                                    draggingEntryId = null
                                                    draggingOriginalIndex = -1
                                                    dragOffset = 0f
                                                    if (id != null && from >= 0 && to >= 0 && from != to) {
                                                        vm.movePlaylistEntry(detail.playlist.id, from, to)
                                                    }
                                                },
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onPlay = {
                                        vm.play(
                                            entry.track,
                                            entries.map { it.track },
                                            detail.playlist.name,
                                            playlistId = detail.playlist.id,
                                        )
                                    },
                                    onMenu = { selectedEntry = entry },
                                    onRemove = {
                                        vm.removeFromPlaylist(detail.playlist.id, entry.entryId)
                                    },
                                )
                            }
                        }
                        if (!editing && visible.isEmpty()) {
                            item("playlist-no-matches") {
                                Text(
                                    "No songs match \"$query\"",
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCoverSheet && detail != null) {
        PlaylistCoverDialog(
            covers = covers,
            selected = detail.playlist.coverUrl,
            vm = vm,
            onSelect = { url ->
                vm.setPlaylistCover(detail.playlist.id, url)
                showCoverSheet = false
            },
            onChooseDevice = { coverPicker.launch("image/*") },
            onReset = {
                vm.setPlaylistCover(detail.playlist.id, null)
                showCoverSheet = false
            },
            onDismiss = { showCoverSheet = false },
        )
    }

    if (showDetails && detail != null) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            containerColor = RevibeColors.SurfaceRaised,
            title = { Text("Name and details", color = RevibeColors.TextPrimary) },
            text = {
                Column {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        singleLine = true,
                        label = { Text("Name", color = RevibeColors.TextTertiary) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = descriptionDraft,
                        onValueChange = { descriptionDraft = it },
                        label = { Text("Description", color = RevibeColors.TextTertiary) },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.renamePlaylist(detail.playlist.id, nameDraft)
                    vm.setPlaylistDescription(detail.playlist.id, descriptionDraft)
                    showDetails = false
                }) { Text("Save", color = RevibeColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { showDetails = false }) { Text("Cancel", color = RevibeColors.TextSecondary) }
            },
        )
    }

    if (sortMenu) {
        AlertDialog(
            onDismissRequest = { sortMenu = false },
            containerColor = RevibeColors.SurfaceRaised,
            title = { Text("Sort playlist", color = RevibeColors.TextPrimary) },
            text = {
                Column {
                    PlaylistSort.entries.forEach { option ->
                        TextButton(onClick = {
                            sort = option
                            sortMenu = false
                        }) {
                            Text(
                                if (sort == option) "✓ ${option.label}" else option.label,
                                color = if (sort == option) RevibeColors.Accent else RevibeColors.TextPrimary,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (confirmDelete && detail != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = RevibeColors.SurfaceRaised,
            title = { Text("Delete \"${detail.playlist.name}\"?", color = RevibeColors.TextPrimary) },
            text = { Text("This cannot be undone.", color = RevibeColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deletePlaylist(detail.playlist.id)
                    vm.goBack()
                }) { Text("Delete", color = RevibeColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = RevibeColors.TextSecondary) }
            },
        )
    }

    selectedEntry?.let { entry ->
        SongOptionsDialog(
            track = entry.track,
            vm = vm,
            onDismiss = { selectedEntry = null },
            onRemove = detail?.let { d -> { vm.removeFromPlaylist(d.playlist.id, entry.entryId) } },
        )
    }

    if (vm.addToPlaylistPlaylistId != null && detail != null && vm.addToPlaylistPlaylistId == detail.playlist.id) {
        AddSongsOverlay(vm = vm, onClose = vm::closeAddToPlaylist)
    }
}

@Composable
private fun plMenuItems(
    editing: Boolean,
    onAddSongs: () -> Unit,
    onEdit: () -> Unit,
    onCover: () -> Unit,
    onDetails: () -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenuItem(
        text = { MenuText("Add songs", Icons.Rounded.Add) },
        onClick = onAddSongs,
    )
    DropdownMenuItem(
        text = { MenuText(if (editing) "Finish editing" else "Edit playlist", if (editing) Icons.Rounded.Check else Icons.Rounded.Edit) },
        onClick = onEdit,
    )
    DropdownMenuItem(
        text = { MenuText("Change cover", Icons.Rounded.Edit) },
        onClick = onCover,
    )
    DropdownMenuItem(
        text = { MenuText("Name and details", Icons.Rounded.Edit) },
        onClick = onDetails,
    )
    DropdownMenuItem(
        text = { MenuText("Find in playlist", Icons.Rounded.Search) },
        onClick = onSearch,
    )
    DropdownMenuItem(
        text = { MenuText("Sort playlist", Icons.Rounded.Sort) },
        onClick = onSort,
    )
    DropdownMenuItem(
        text = { MenuText("Delete playlist", Icons.Rounded.Delete, danger = true) },
        onClick = onDelete,
    )
}

@Composable
private fun MenuText(text: String, icon: ImageVector? = null, danger: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (danger) RevibeColors.Danger else RevibeColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text,
            style = RevibeType.label,
            color = if (danger) RevibeColors.Danger else RevibeColors.TextPrimary,
        )
    }
}

@Composable
internal fun DetailBackdrop(url: String?, seed: String?, vm: AppViewModel) {
    RevibeArtworkBackground(
        url = url,
        loader = vm.artworkLoader,
        modifier = Modifier.fillMaxSize(),
        placeholderSeed = seed,
        scrimStart = RevibeColors.Base.copy(alpha = 0.30f),
        scrimMiddle = RevibeColors.Base.copy(alpha = 0.58f),
        scrimEnd = RevibeColors.Base.copy(alpha = 0.97f),
        blurRadius = 64.dp,
    )
}

@Composable
internal fun DetailTopBarOverlay(
    onBack: () -> Unit,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    menu: @Composable () -> Unit,
    showMenu: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleAction(Icons.Rounded.ArrowBack, "Back", onBack)
        Spacer(Modifier.weight(1f))
        if (showMenu) {
            Box {
                CircleAction(Icons.Rounded.MoreVert, "More options", onMenuOpen)
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = onMenuDismiss,
                    modifier = Modifier.background(RevibeColors.SurfaceRaised),
                ) {
                    menu()
                }
            }
        }
    }
}

@Composable
private fun CircleAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.38f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun DetailHero(
    title: String,
    creator: String,
    creatorInitial: String,
    meta: String,
    spotify: Boolean = false,
    cover: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    onCreatorClick: (() -> Unit)? = null,
    pills: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(260.dp)) { cover() }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                title,
                style = RevibeType.heading.copy(fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold),
                color = RevibeColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (spotify) {
                Spacer(Modifier.height(8.dp))
                SpotifyBadge(size = 14.dp)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        creatorInitial,
                        style = RevibeType.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = RevibeColors.TextPrimary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    creator,
                    style = RevibeType.bodyStrong.copy(fontSize = 14.sp),
                    color = RevibeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .then(if (onCreatorClick != null) Modifier.clickable(onClick = onCreatorClick) else Modifier),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Public,
                    contentDescription = null,
                    tint = RevibeColors.TextTertiary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    meta,
                    style = RevibeType.caption.copy(fontSize = 12.sp),
                    color = RevibeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                content = actions,
            )
            if (pills != null) {
                Spacer(Modifier.height(12.dp))
                pills()
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
internal fun ActionIcon(
    icon: ImageVector,
    label: String,
    tint: Color = RevibeColors.TextPrimary,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(42.dp)) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun PlaylistPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(50))
            .background(RevibeColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = RevibeColors.TextPrimary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            label,
            style = RevibeType.label.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
            color = RevibeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PlaylistCoverDialog(
    covers: List<String>,
    selected: String?,
    vm: AppViewModel,
    onSelect: (String) -> Unit,
    onChooseDevice: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RevibeColors.SurfaceRaised,
        title = { Text("Playlist cover", color = RevibeColors.TextPrimary) },
        text = {
            Column {
                Text(
                    "Choose a song cover from this playlist, or pick an image from your device.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                if (covers.isEmpty()) {
                    Text(
                        "This playlist has no song artwork yet.",
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(covers.take(16), key = { it }) { url ->
                            Box(
                                Modifier
                                    .size(82.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(
                                        width = if (selected == url) 2.dp else 1.dp,
                                        color = if (selected == url) RevibeColors.Accent else Color.White.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(6.dp),
                                    )
                                    .clickable { onSelect(url) },
                            ) {
                                RevibeArtworkFill(
                                    url,
                                    vm.artworkLoader,
                                    Modifier.fillMaxSize(),
                                    cornerRadius = 0.dp,
                                    maxSizePx = 300,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onChooseDevice, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = RevibeColors.TextPrimary,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Choose image from device", color = RevibeColors.TextPrimary, modifier = Modifier.weight(1f))
                }
                if (selected != null) {
                    TextButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                        Text("Use the first song's cover", color = RevibeColors.TextSecondary, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = RevibeColors.TextSecondary) }
        },
    )
}

@Composable
private fun DragHandle(
    dragging: Boolean,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val start by rememberUpdatedState(onDragStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onDragEnd)
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (dragging) RevibeColors.Accent.copy(alpha = 0.18f) else Color.Transparent)
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { start() },
                    onDragEnd = { end() },
                    onDragCancel = { end() },
                    onDrag = { change, amount ->
                        change.consume()
                        drag(amount.y)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Menu,
            contentDescription = "Drag to reorder",
            tint = if (dragging) RevibeColors.Accent else RevibeColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun DetailSongRow(
    track: Track,
    vm: AppViewModel,
    playing: Boolean,
    showDuration: Boolean = false,
    editing: Boolean = false,
    dragging: Boolean = false,
    dragHandle: (@Composable () -> Unit)? = null,
    onPlay: () -> Unit,
    onMenu: () -> Unit,
    onRemove: () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !editing, onClick = onPlay)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(
            track.artworkUrl ?: track.localPath,
            vm.artworkLoader,
            Modifier.size(52.dp),
            cornerRadius = 4.dp,
            placeholderSeed = track.title,
            maxSizePx = 256,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = RevibeType.body.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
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
                style = RevibeType.caption.copy(fontSize = 12.5.sp),
                color = RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (editing) {
            dragHandle?.invoke()
            IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Remove from playlist",
                    tint = RevibeColors.Danger,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            if (showDuration && track.durationMs > 0) {
                Text(
                    rowDurationLabel(track.durationMs),
                    style = RevibeType.caption.copy(fontSize = 12.sp),
                    color = RevibeColors.TextTertiary,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(38.dp)) {
                Icon(
                    Icons.Rounded.MoreVert,
                    contentDescription = "Song options",
                    tint = RevibeColors.TextTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
internal fun SongOptionsDialog(
    track: Track,
    vm: AppViewModel,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RevibeColors.SurfaceRaised,
        title = {
            Text(
                track.title,
                color = RevibeColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column {
                Text(track.artist, color = RevibeColors.TextSecondary)
                Spacer(Modifier.height(12.dp))
                DialogAction("Play next") {
                    vm.playNext(track)
                    onDismiss()
                }
                DialogAction("Add to queue") {
                    vm.addToQueue(track)
                    onDismiss()
                }
                DialogAction("Add to playlist") {
                    vm.addToPlaylistTrack = track
                    onDismiss()
                }
                DialogAction(if (vm.isLiked(track.id)) "Remove from Liked Songs" else "Like song") {
                    vm.toggleLike(track)
                    onDismiss()
                }
                if (onRemove != null) {
                    DialogAction("Remove from this playlist", danger = true) {
                        onRemove()
                        onDismiss()
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close", color = RevibeColors.TextSecondary) }
        },
    )
}

@Composable
private fun DialogAction(label: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            color = if (danger) RevibeColors.Danger else RevibeColors.TextPrimary,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AddSongsOverlay(vm: AppViewModel, onClose: () -> Unit) {
    BackHandler { onClose() }
    val query = vm.addToPlaylistQuery
    val showingSuggestions = query.isBlank()
    val tracks = if (showingSuggestions) vm.addToPlaylistSuggestions else vm.addToPlaylistResults
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(RevibeColors.Base)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = RevibeColors.TextPrimary)
            }
            Text(
                "Add songs",
                style = RevibeType.heading.copy(fontSize = 22.sp),
                color = RevibeColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) {
                Text("Done", style = RevibeType.label.copy(fontWeight = FontWeight.Bold), color = RevibeColors.Accent)
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = vm::onAddToPlaylistQueryChange,
            singleLine = true,
            placeholder = { Text("Search songs", color = RevibeColors.TextTertiary) },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = RevibeColors.TextSecondary, modifier = Modifier.size(20.dp))
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = vm::clearAddToPlaylistQuery) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = RevibeColors.TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .focusRequester(focusRequester),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (showingSuggestions) "Suggested songs" else "Tracks matching \"${query.trim()}\"",
            style = RevibeType.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = RevibeColors.TextTertiary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        when {
            vm.addToPlaylistLoading && tracks.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp)
            }
            vm.addToPlaylistError != null -> EmptyState(
                "Could not search songs",
                vm.addToPlaylistError.orEmpty(),
            )
            tracks.isEmpty() -> EmptyState(
                if (showingSuggestions) "No suggestions yet" else "No songs found",
                if (showingSuggestions) "Search for a song to add." else "Try a different search.",
            )
            else -> LazyColumn(Modifier.fillMaxSize().weight(1f)) {
                items(tracks, key = { it.id }) { track ->
                    AddSongRow(
                        track = track,
                        vm = vm,
                        added = track.id in vm.addToPlaylistAddedIds,
                        onAdd = { vm.addTrackToOpenPlaylist(track) },
                    )
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

@Composable
private fun AddSongRow(track: Track, vm: AppViewModel, added: Boolean, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(
            track.artworkUrl ?: track.localPath,
            vm.artworkLoader,
            Modifier.size(48.dp),
            cornerRadius = 4.dp,
            placeholderSeed = track.title,
            maxSizePx = 256,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = RevibeType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (added) RevibeColors.Accent.copy(alpha = 0.18f) else RevibeColors.SurfaceRaised)
                .clickable(enabled = !added, onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (added) Icons.Rounded.Check else Icons.Rounded.Add,
                contentDescription = if (added) "Added" else "Add song",
                tint = if (added) RevibeColors.Accent else RevibeColors.TextPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PlaylistSearchBar(query: String, onQueryChange: (String) -> Unit, onClose: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Search this playlist", color = RevibeColors.TextTertiary) },
            singleLine = true,
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = RevibeColors.TextSecondary, modifier = Modifier.size(18.dp))
            },
            trailingIcon = {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close search", tint = RevibeColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
            },
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
        )
    }
}

@Composable
fun LikedScreen(vm: AppViewModel) {
    val tracks = vm.likedTracks
    val player by vm.playerState.collectAsState()
    val account by vm.accountState.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }
    var selectedTrack by remember { mutableStateOf<Track?>(null) }
    val creator = (account as? AccountState.SignedIn)?.let { signed ->
        signed.user.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: signed.user.email.substringBefore('@')
    } ?: "You"
    val totalMs = tracks.sumOf { it.durationMs }
    val withDuration = tracks.count { it.durationMs > 0 }
    val isCurrentLiked = vm.playingPlaylistId == null &&
        vm.playingAlbumId == null &&
        player.contextName == "Liked Songs" &&
        player.current != null

    Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
        DetailBackdrop(tracks.firstOrNull()?.artworkUrl, "Liked Songs", vm)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            item("liked-top-bar") {
                DetailTopBarOverlay(
                    onBack = vm::goBack,
                    menuOpen = menuOpen,
                    onMenuOpen = { menuOpen = true },
                    onMenuDismiss = { menuOpen = false },
                    menu = {
                        DropdownMenuItem(
                            text = { MenuText("Play all") },
                            onClick = {
                                menuOpen = false
                                vm.playLiked()
                            },
                        )
                        DropdownMenuItem(
                            text = { MenuText("Shuffle play") },
                            onClick = {
                                menuOpen = false
                                vm.playLiked(shuffled = true)
                            },
                        )
                    },
                )
            }
            item("liked-hero") {
                DetailHero(
                    title = "Liked Songs",
                    creator = creator,
                    creatorInitial = creator.take(1).uppercase(),
                    meta = buildString {
                        append("Playlist")
                        if (totalMs > 0 && withDuration * 2 >= tracks.size) {
                            append(" · ").append(formatTotalDuration(totalMs))
                        }
                        append(" · ${tracks.size} ${if (tracks.size == 1) "song" else "songs"}")
                    },
                    cover = { LikedSongsCover() },
                    actions = {
                        ActionIcon(Icons.Rounded.Shuffle, "Shuffle") {
                            if (tracks.isNotEmpty()) vm.playLiked(shuffled = true)
                        }
                        PlayCircle(
                            playing = isCurrentLiked && player.isPlaying,
                            onClick = {
                                if (isCurrentLiked) {
                                    vm.togglePlayPause()
                                } else if (tracks.isNotEmpty()) {
                                    vm.playLiked()
                                }
                            },
                            size = 56.dp,
                            iconSize = 28.dp,
                        )
                    },
                )
            }
            if (tracks.isEmpty()) {
                item("liked-empty") {
                    EmptyState("No liked songs yet", "Tap the heart on a song and it will land here.")
                }
            } else {
                itemsIndexed(tracks, key = { _, track -> track.id }) { _, track ->
                    DetailSongRow(
                        track = track,
                        vm = vm,
                        playing = player.current?.id == track.id,
                        onPlay = { vm.play(track, tracks, "Liked Songs") },
                        onMenu = { selectedTrack = track },
                    )
                }
            }
        }
    }

    selectedTrack?.let { track ->
        SongOptionsDialog(
            track = track,
            vm = vm,
            onDismiss = { selectedTrack = null },
        )
    }
}

@Composable
private fun LikedSongsCover() {
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF6C4DFF), Color(0xFFB9C7FF)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Favorite,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(96.dp),
        )
    }
}

@Composable
private fun LoadingPane() {
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = RevibeColors.Accent, strokeWidth = 2.dp)
    }
}

private fun rowDurationLabel(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

private fun formatTotalDuration(ms: Long): String {
    val minutes = (ms / 60_000L).coerceAtLeast(0)
    val hours = minutes / 60
    val remainder = minutes % 60
    return if (hours > 0) "${hours}h ${remainder}min" else "${minutes}min"
}

private fun copyPlaylistCover(context: Context, uri: Uri, playlistId: String): String? = runCatching {
    val dir = File(context.filesDir, "playlist_covers").apply { mkdirs() }
    val safeId = playlistId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40).ifBlank { "playlist" }
    val target = File(dir, "$safeId-${System.currentTimeMillis()}.jpg")
    context.contentResolver.openInputStream(uri)?.use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    } ?: return@runCatching null
    target.takeIf { it.length() > 0 }?.absolutePath
}.getOrNull()
