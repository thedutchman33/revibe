package com.revibe.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.model.AlbumDetail
import com.revibe.model.ArtistDetail
import com.revibe.model.PlaylistTrackEntry
import com.revibe.model.formatDuration
import com.revibe.platform.formatAddedDate
import com.revibe.playback.PlayerState
import com.revibe.ui.AppViewModel
import com.revibe.ui.PlaylistDetail
import com.revibe.ui.components.Artwork
import com.revibe.ui.components.ButtonKind
import com.revibe.ui.components.CaptionLabel
import com.revibe.ui.components.EmptyState
import com.revibe.ui.components.HDivider
import com.revibe.ui.components.IconAction
import com.revibe.ui.components.SpotifyBadge
import com.revibe.ui.components.MediaCard
import com.revibe.ui.components.Modal
import com.revibe.ui.components.RevibeButton
import com.revibe.ui.components.RevibeTextField
import com.revibe.ui.components.SectionHeader
import com.revibe.ui.components.SkeletonBlock
import com.revibe.ui.components.TrackMenu
import com.revibe.ui.components.TrackRow
import com.revibe.ui.components.gradientFor
import com.revibe.ui.toMediaItem
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import com.revibe.ui.theme.LocalAccent

@Composable
fun AlbumScreen(vm: AppViewModel) {
    val state by vm.playerState.collectAsState()
    val detail = vm.albumDetail
    when {
        vm.detailLoading -> DetailSkeleton()
        detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                title = "Album unavailable",
                message = vm.detailError ?: "This album could not be loaded.",
                action = "Go back",
                onAction = vm::goBack,
            )
        }
        else -> AlbumBody(vm, detail, state)
    }
}

@Composable
private fun AlbumBody(vm: AppViewModel, detail: AlbumDetail, state: PlayerState) {
    var query by remember(detail.album.id) { mutableStateOf("") }
    var searchOpen by remember(detail.album.id) { mutableStateOf(false) }
    var sort by remember(detail.album.id) { mutableStateOf(AlbumSort.ALBUM) }
    var sortOpen by remember { mutableStateOf(false) }

    val entries = remember(detail) {
        detail.tracks.mapIndexed { index, track ->
            PlaylistTrackEntry(
                track = track,
                addedAt = 0L,
                entryId = "${track.id}:$index",
                position = index + 1,
            )
        }
    }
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
            AlbumSort.ALBUM -> filtered
            AlbumSort.TITLE -> filtered.sortedBy { it.track.title.lowercase() }
            AlbumSort.ARTIST -> filtered.sortedBy { it.track.artist.lowercase() }
        }
    }
    val isCurrentAlbum = vm.playingAlbumId == detail.album.id && state.current != null
    val liked = if (detail.album.isPlaylist) {
        vm.isPlaylistSaved(detail.album.title)
    } else {
        vm.isAlbumLiked(detail.album.id)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            item("album-header") {
                AlbumHeader(
                    detail = detail,
                    liked = liked,
                    playing = isCurrentAlbum && state.isPlaying,
                    searchOpen = searchOpen,
                    onToggleSearch = {
                        searchOpen = !searchOpen
                        if (!searchOpen) query = ""
                    },
                    sort = sort,
                    sortOpen = sortOpen,
                    onSortOpen = { sortOpen = true },
                    onSortDismiss = { sortOpen = false },
                    onSortSelect = { sort = it; sortOpen = false },
                    onPlay = { if (isCurrentAlbum) vm.togglePlayPause() else vm.playAlbum(detail) },
                    onShuffle = { vm.playAlbum(detail, shuffled = true) },
                    onToggleLike = {
                        if (detail.album.isPlaylist) vm.toggleSavedPlaylist(detail) else vm.toggleLikedAlbum(detail.album)
                    },
                    onImport = { vm.importYouTubePlaylist(detail) },
                    onOpenArtist = { detail.album.artistId?.let(vm::openArtist) },
                    importing = vm.importingPlaylist,
                )
            }
            if (searchOpen) {
                item("album-search") {
                    PlaylistSearchField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                        placeholder = "Search in album",
                    )
                }
            }
            if (detail.tracks.any { it.isArchived }) {
                item("album-archived") {
                    Text(
                        "Some tracks were saved by an older ReVibe build from a retired catalog. They stay in your library but can't be played; search the catalog to add them again.",
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
            item("album-table-header") {
                PlaylistTableHeader(showAlbum = false, showDate = false)
            }
            if (detail.tracks.isEmpty()) {
                item("album-empty") {
                    EmptyState(
                        title = "This album is empty",
                        message = "No tracks are available for this release.",
                        action = "Go back",
                        onAction = vm::goBack,
                    )
                }
            } else if (visible.isEmpty()) {
                item("album-no-matches") {
                    Text(
                        "No songs match \"$query\" in this album.",
                        style = RevibeType.body,
                        color = RevibeColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                    )
                }
            } else {
                itemsIndexed(visible, key = { _, entry -> entry.entryId }) { index, entry ->
                    PlaylistTrackRow(
                        entry = entry,
                        index = index + 1,
                        showAlbum = false,
                        showDate = false,
                        showGoToAlbum = false,
                        isCurrent = state.current?.id == entry.track.id,
                        isPlaying = state.isPlaying,
                        liked = vm.isLiked(entry.track.id),
                        onPlay = {
                            vm.play(
                                entry.track,
                                detail.tracks,
                                detail.album.title,
                                albumId = detail.album.id,
                            )
                        },
                        onToggleLike = { vm.toggleLike(entry.track) },
                        onAddToPlaylist = { vm.addToPlaylistTrack = entry.track },
                        onAddToQueue = { vm.addToQueue(entry.track) },
                        onPlayNext = { vm.playNext(entry.track) },
                        onOpenArtist = { vm.openArtist(entry.track.artistId) },
                        onOpenAlbum = { vm.navigateToAlbumId(entry.track.albumId) },
                    )
                }
            }
        }
    }
}

private enum class AlbumSort(val label: String) {
    ALBUM("Album order"),
    TITLE("Title"),
    ARTIST("Artist"),
}

@Composable
internal fun CollectionHeader(
    kind: String,
    title: String,
    creator: String,
    creatorInitial: String,
    meta: String,
    coverUrl: String?,
    coverSeed: String,
    playing: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    spotify: Boolean = false,
    onCreatorClick: (() -> Unit)? = null,
    fallbackTint: Color? = null,
    coverBrush: Brush? = null,
    coverPlaceholder: @Composable BoxScope.() -> Unit = {
        Icon(
            Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(64.dp),
        )
    },
    actions: @Composable RowScope.() -> Unit = {},
    controls: @Composable RowScope.() -> Unit = {},
    pills: @Composable RowScope.() -> Unit = {},
) {
    var tint by remember(coverSeed) { mutableStateOf(fallbackTint ?: Color(0xFF4B4B4B)) }
    val titleSize = when {
        title.length <= 10 -> 72.sp
        title.length <= 16 -> 58.sp
        title.length <= 24 -> 44.sp
        else -> 36.sp
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        tint.copy(alpha = 0.94f),
                        tint.copy(alpha = 0.58f),
                        RevibeColors.Surface,
                    ),
                ),
            )
            .padding(top = 18.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            val compact = maxWidth < 620.dp
            val coverSize = if (compact) 160.dp else 216.dp
            val effectiveTitleSize = if (compact) {
                when {
                    title.length <= 10 -> 48.sp
                    title.length <= 16 -> 30.sp
                    else -> 26.sp
                }
            } else {
                titleSize
            }
            Row {
                Box(
                    Modifier
                        .size(coverSize)
                        .clip(RoundedCornerShape(8.dp))
                        .background(coverBrush ?: gradientFor(coverSeed))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (coverUrl != null) {
                        Artwork(
                            url = coverUrl,
                            modifier = Modifier.fillMaxSize(),
                            cornerRadius = 8.dp,
                            onArtworkLoaded = { tint = it.dominantColor },
                        )
                    } else {
                        coverPlaceholder()
                    }
                }
                Spacer(Modifier.width(if (compact) 20.dp else 24.dp))
                Column(
                    Modifier.height(coverSize).weight(1f),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            kind,
                            style = RevibeType.caption.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = RevibeColors.TextPrimary.copy(alpha = 0.9f),
                        )
                        if (spotify) SpotifyBadge(size = 12.dp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        title,
                        style = RevibeType.hero.copy(
                            fontSize = effectiveTitleSize,
                            lineHeight = (effectiveTitleSize.value * 1.06f).sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (if (compact) -1.2 else -2.4).sp,
                        ),
                        color = RevibeColors.TextPrimary,
                        maxLines = if (compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(if (compact) 8.dp else 14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).background(RevibeColors.Accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                creatorInitial,
                                style = RevibeType.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                color = RevibeColors.OnAccent,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            creator,
                            style = RevibeType.caption.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                            color = RevibeColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .then(
                                    if (onCreatorClick != null) {
                                        Modifier
                                            .clickable(onClick = onCreatorClick)
                                            .pointerHoverIcon(PointerIcon.Hand)
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                        if (!compact) {
                            Text(
                                "  ·  $meta",
                                style = RevibeType.caption.copy(fontSize = 14.sp),
                                color = RevibeColors.TextPrimary.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (compact) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            meta,
                            style = RevibeType.caption.copy(fontSize = 13.sp),
                            color = RevibeColors.TextPrimary.copy(alpha = 0.72f),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(RevibeColors.Accent)
                    .clickable(onClick = onPlay)
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "Pause" else "Play",
                    tint = RevibeColors.OnAccent,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            PlaylistActionIcon(Icons.Rounded.Shuffle, "Shuffle", onShuffle)
            actions()
            Spacer(Modifier.weight(1f))
            controls()
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = pills,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AlbumHeader(
    detail: AlbumDetail,
    liked: Boolean,
    playing: Boolean,
    searchOpen: Boolean,
    onToggleSearch: () -> Unit,
    sort: AlbumSort,
    sortOpen: Boolean,
    onSortOpen: () -> Unit,
    onSortDismiss: () -> Unit,
    onSortSelect: (AlbumSort) -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onToggleLike: () -> Unit,
    onImport: () -> Unit,
    onOpenArtist: () -> Unit,
    importing: Boolean,
) {
    var optionsOpen by remember { mutableStateOf(false) }
    val tracks = detail.tracks
    val artistId = detail.album.artistId
    val saveLabel = if (detail.album.isPlaylist) "Save playlist" else "Save album"
    val totalDuration = tracks.sumOf { it.durationMs }
    val coverUrl = detail.album.artworkUrl ?: tracks.firstNotNullOfOrNull { it.artworkUrl ?: it.localPath }
    val meta = buildString {
        detail.album.year?.let { append(it).append(" · ") }
        append(tracks.size).append(if (tracks.size == 1) " song" else " songs")
        if (totalDuration > 0) append(" · ").append(formatCollectionDuration(totalDuration))
    }

    CollectionHeader(
        kind = if (detail.album.isPlaylist) "Playlist" else "Album",
        title = detail.album.title,
        creator = detail.album.artist,
        creatorInitial = detail.album.artist.take(1).uppercase(),
        meta = meta,
        coverUrl = coverUrl,
        coverSeed = detail.album.id,
        playing = playing,
        onPlay = onPlay,
        onShuffle = onShuffle,
        onCreatorClick = onOpenArtist,
        actions = {
            PlaylistActionIcon(
                if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                if (liked) "Remove from library" else saveLabel,
                onToggleLike,
            )
            Box {
                PlaylistActionIcon(Icons.Rounded.MoreHoriz, "More album options") { optionsOpen = true }
                DropdownMenu(
                    expanded = optionsOpen,
                    onDismissRequest = { optionsOpen = false },
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(RevibeColors.SurfaceRaised),
                ) {
                    DropdownMenuItem(
                        text = { Text(if (liked) "Remove from library" else saveLabel, style = RevibeType.label, color = RevibeColors.TextPrimary) },
                        onClick = { optionsOpen = false; onToggleLike() },
                    )
                    if (artistId != null) {
                        DropdownMenuItem(
                            text = { Text("Go to artist", style = RevibeType.label, color = RevibeColors.TextPrimary) },
                            onClick = { optionsOpen = false; onOpenArtist() },
                        )
                    }
                }
            }
        },
        controls = {
            IconAction(
                Icons.Rounded.Search,
                contentDescription = "Search in album",
                onClick = onToggleSearch,
                size = 34.dp,
                iconSize = 20.dp,
                tint = if (searchOpen) RevibeColors.TextPrimary else RevibeColors.TextSecondary,
            )
            Box {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onSortOpen)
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
                    Icon(Icons.Rounded.Sort, contentDescription = null, tint = RevibeColors.TextPrimary, modifier = Modifier.size(16.dp))
                }
                DropdownMenu(
                    expanded = sortOpen,
                    onDismissRequest = onSortDismiss,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(RevibeColors.SurfaceRaised),
                ) {
                    AlbumSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    option.label,
                                    style = RevibeType.label,
                                    color = if (option == sort) RevibeColors.Accent else RevibeColors.TextPrimary,
                                )
                            },
                            onClick = { onSortSelect(option) },
                        )
                    }
                }
            }
        },
        pills = {
            PlaylistPill(
                if (liked) "Saved" else saveLabel,
                if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                onToggleLike,
            )
            if (artistId != null) {
                PlaylistPill("Go to artist", Icons.Rounded.Person, onOpenArtist)
            }
            if (detail.album.isPlaylist) {
                PlaylistPill(
                    if (importing) "Importing…" else "Import to library",
                    Icons.Rounded.Add,
                    onImport,
                )
            }
        },
    )
}

@Composable
fun ArtistScreen(vm: AppViewModel) {
    val state by vm.playerState.collectAsState()
    val detail = vm.artistDetail
    when {
        vm.detailLoading -> DetailSkeleton()
        detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                title = "Artist unavailable",
                message = vm.detailError ?: "This artist could not be loaded.",
                action = "Go back",
                onAction = vm::goBack,
            )
        }
        else -> ArtistBody(vm, detail, state)
    }
}

@Composable
private fun ArtistBody(vm: AppViewModel, detail: ArtistDetail, state: PlayerState) {
    val followed = vm.isArtistFollowed(detail.artist.id)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 6.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(LocalAccent.current.copy(alpha = 0.12f), Color.Transparent)),
                    )
                    .padding(bottom = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Artwork(
                        detail.artist.imageUrl ?: detail.albums.firstOrNull()?.artworkUrl,
                        Modifier.size(188.dp),
                        cornerRadius = 94.dp,
                    )
                    Spacer(Modifier.width(26.dp))
                    Column(Modifier.weight(1f)) {
                        CaptionLabel("Artist")
                        Spacer(Modifier.height(4.dp))
                        Text(
                            detail.artist.name,
                            style = RevibeType.hero.copy(fontSize = 44.sp, lineHeight = 48.sp),
                            color = RevibeColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        detail.artist.genre?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, style = RevibeType.caption, color = RevibeColors.TextSecondary)
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RevibeButton(
                                text = if (followed) "Following" else "Follow",
                                onClick = { vm.toggleFollowArtist(detail.artist) },
                                kind = if (followed) ButtonKind.Outline else ButtonKind.Accent,
                            )
                            if (detail.topTracks.isNotEmpty()) {
                                RevibeButton(
                                    "Play",
                                    { vm.playArtistTop(detail.topTracks, detail.artist.name) },
                                    kind = ButtonKind.Outline,
                                    icon = Icons.Rounded.PlayArrow,
                                )
                            }
                        }
                    }
                }
            }
        }
        detail.bio?.let { bio ->
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(RevibeColors.Surface)
                        .padding(18.dp),
                ) {
                    CaptionLabel("About")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        bio,
                        style = RevibeType.body,
                        color = RevibeColors.TextSecondary,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Biography from Wikipedia, CC BY-SA 4.0", style = RevibeType.caption, color = RevibeColors.TextTertiary)
                }
            }
        }
        if (detail.topTracks.isNotEmpty()) {
            item {
                Column {
                    SectionHeader("Popular", subtitle = "Top matches in this storefront")
                    Spacer(Modifier.height(8.dp))
                    detail.topTracks.take(6).forEachIndexed { index, track ->
                        TrackRow(
                            track = track,
                            index = index + 1,
                            isCurrent = state.current?.id == track.id,
                            isPlaying = state.isPlaying,
                            liked = vm.isLiked(track.id),
                            onPlay = { vm.play(track, detail.topTracks, detail.artist.name) },
                            onToggleLike = { vm.toggleLike(track) },
                            onAddToPlaylist = { vm.addToPlaylistTrack = track },
                            onAddToQueue = { vm.addToQueue(track) },
                            onPlayNext = { vm.playNext(track) },
                            onOpenArtist = { vm.openArtist(track.artistId) },
                            onOpenAlbum = { vm.navigateToAlbumId(track.albumId) },
                            showArtwork = true,
                            showAlbum = false,
                        )
                    }
                }
            }
        }
        if (detail.albums.isNotEmpty()) {
            item {
                Column {
                    SectionHeader("Discography")
                    Spacer(Modifier.height(14.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(detail.albums, key = { it.id }) { album ->
                            MediaCard(
                                item = album.toMediaItem(),
                                onOpen = { vm.openAlbum(album) },
                                onPlay = { vm.playAlbumById(album.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class PlaylistSort(val label: String) {
    CUSTOM("Custom order"),
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
    RECENTLY_ADDED("Recently added"),
}

@Composable
fun PlaylistScreen(vm: AppViewModel) {
    val detail = vm.playlistDetail
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showPublish by remember { mutableStateOf(false) }
    var newName by remember(detail?.playlist?.name) { mutableStateOf(detail?.playlist?.name.orEmpty()) }
    var newDescription by remember(detail?.playlist?.description) { mutableStateOf(detail?.playlist?.description.orEmpty()) }

    Box(Modifier.fillMaxSize()) {
        when {
            vm.detailLoading -> DetailSkeleton()
            detail == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(
                    title = "Playlist unavailable",
                    message = vm.detailError ?: "This playlist no longer exists.",
                    action = "Go back",
                    onAction = vm::goBack,
                )
            }
            else -> PlaylistBody(
                vm = vm,
                detail = detail,
                onRename = {
                    newName = detail.playlist.name
                    newDescription = detail.playlist.description
                    showRename = true
                },
                onDelete = { showDelete = true },
                onPublish = { showPublish = true },
            )
        }

        if (showRename) {
            Modal(onDismiss = { showRename = false }) {
                Column {
                    Text("Name & details", style = RevibeType.heading, color = RevibeColors.TextPrimary)
                    Spacer(Modifier.height(14.dp))
                    RevibeTextField(newName, { newName = it }, placeholder = "Playlist name")
                    Spacer(Modifier.height(10.dp))
                    RevibeTextField(newDescription, { newDescription = it }, placeholder = "Add an optional description")
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.align(Alignment.End)) {
                        RevibeButton("Cancel", { showRename = false }, kind = ButtonKind.Ghost)
                        RevibeButton("Save", {
                            vm.renamePlaylist(detail?.playlist?.id.orEmpty(), newName)
                            vm.setPlaylistDescription(detail?.playlist?.id.orEmpty(), newDescription)
                            showRename = false
                        })
                    }
                }
            }
        }
        if (showPublish && detail != null) {
            DeveloperChoiceEditorDialog(
                vm = vm,
                playlist = detail.playlist,
                publication = vm.developerChoicePublicationFor(detail.playlist.id),
                onDismiss = { showPublish = false },
            )
        }
        if (showDelete) {
            Modal(onDismiss = { showDelete = false }) {
                Column {
                    Text("Delete this playlist?", style = RevibeType.heading, color = RevibeColors.TextPrimary)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "The playlist will be removed from your library. The music itself is not deleted.",
                        style = RevibeType.body,
                        color = RevibeColors.TextSecondary,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.align(Alignment.End)) {
                        RevibeButton("Cancel", { showDelete = false }, kind = ButtonKind.Ghost)
                        RevibeButton("Delete", { showDelete = false; detail?.let { vm.deletePlaylist(it.playlist.id) } })
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistBody(
    vm: AppViewModel,
    detail: PlaylistDetail,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onPublish: () -> Unit,
) {
    val state by vm.playerState.collectAsState()
    var query by remember(detail.playlist.id) { mutableStateOf("") }
    var searchOpen by remember(detail.playlist.id) { mutableStateOf(false) }
    var sort by remember(detail.playlist.id) { mutableStateOf(PlaylistSort.CUSTOM) }
    var sortOpen by remember { mutableStateOf(false) }

    val entries = remember(detail) {
        detail.entries.ifEmpty {
            detail.tracks.mapIndexed { index, track ->
                PlaylistTrackEntry(
                    track = track,
                    addedAt = detail.playlist.createdAt,
                    entryId = "legacy:$index",
                    position = index + 1,
                )
            }
        }
    }
    val isCurrentPlaylist = vm.playingPlaylistId == detail.playlist.id && state.current != null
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
            PlaylistSort.CUSTOM -> filtered
            PlaylistSort.TITLE -> filtered.sortedBy { it.track.title.lowercase() }
            PlaylistSort.ARTIST -> filtered.sortedBy { it.track.artist.lowercase() }
            PlaylistSort.ALBUM -> filtered.sortedBy { it.track.album.lowercase() }
            PlaylistSort.RECENTLY_ADDED -> filtered.sortedByDescending { it.addedAt }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showAlbum = maxWidth >= 620.dp
        val showDate = maxWidth >= 660.dp
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            item("playlist-header") {
                PlaylistHeader(
                    detail = detail,
                    entries = entries,
                    query = query,
                    onQueryChange = { query = it },
                    searchOpen = searchOpen,
                    onToggleSearch = {
                        searchOpen = !searchOpen
                        if (!searchOpen) query = ""
                    },
                    sort = sort,
                    sortOpen = sortOpen,
                    onSortOpen = { sortOpen = true },
                    onSortDismiss = { sortOpen = false },
                    onSortSelect = { sort = it; sortOpen = false },
                    playing = isCurrentPlaylist && state.isPlaying,
                    onPlay = {
                        if (isCurrentPlaylist) vm.togglePlayPause() else vm.playPlaylist(detail)
                    },
                    onShuffle = { vm.playPlaylist(detail, shuffled = true) },
                    onAddSongs = { vm.openAddToPlaylist(detail.playlist.id) },
                    onRename = onRename,
                    onDelete = onDelete,
                    onPublish = onPublish,
                    canPublish = vm.isAdmin,
                    published = vm.developerChoicePublicationFor(detail.playlist.id) != null,
                )
            }

            if (searchOpen) {
                item("playlist-search") {
                    PlaylistSearchField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }
            }

            if (entries.isEmpty()) {
                item("empty") {
                    EmptyState(
                        title = "This playlist is empty",
                        message = "Search for songs and add them right from the panel.",
                        action = "Add songs",
                        onAction = { vm.openAddToPlaylist(detail.playlist.id) },
                    )
                }
            } else {
                item("table-header") {
                    PlaylistTableHeader(showAlbum = showAlbum, showDate = showDate)
                }
                if (visible.isEmpty()) {
                    item("no-matches") {
                        Text(
                            "No songs match \"$query\" in this playlist.",
                            style = RevibeType.body,
                            color = RevibeColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                        )
                    }
                }
                itemsIndexed(visible, key = { _, entry -> entry.entryId }) { index, entry ->
                    PlaylistTrackRow(
                        entry = entry,
                        index = index + 1,
                        showAlbum = showAlbum,
                        showDate = showDate,
                        isCurrent = state.current?.id == entry.track.id,
                        isPlaying = state.isPlaying,
                        liked = vm.isLiked(entry.track.id),
                        onPlay = {
                            vm.play(
                                entry.track,
                                entries.map { it.track },
                                detail.playlist.name,
                                playlistId = detail.playlist.id,
                            )
                        },
                        onToggleLike = { vm.toggleLike(entry.track) },
                        onAddToPlaylist = { vm.addToPlaylistTrack = entry.track },
                        onAddToQueue = { vm.addToQueue(entry.track) },
                        onPlayNext = { vm.playNext(entry.track) },
                        onOpenArtist = { vm.openArtist(entry.track.artistId) },
                        onOpenAlbum = { vm.navigateToAlbumId(entry.track.albumId) },
                        onRemove = { vm.removeFromPlaylist(detail.playlist.id, entry.entryId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    detail: PlaylistDetail,
    entries: List<PlaylistTrackEntry>,
    query: String,
    onQueryChange: (String) -> Unit,
    searchOpen: Boolean,
    onToggleSearch: () -> Unit,
    sort: PlaylistSort,
    sortOpen: Boolean,
    onSortOpen: () -> Unit,
    onSortDismiss: () -> Unit,
    onSortSelect: (PlaylistSort) -> Unit,
    playing: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onAddSongs: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onPublish: () -> Unit,
    canPublish: Boolean,
    published: Boolean,
) {
    var optionsOpen by remember { mutableStateOf(false) }
    val tracks = entries.map { it.track }
    val coverUrl = tracks.firstNotNullOfOrNull { it.artworkUrl ?: it.localPath }
    val totalDuration = tracks.sumOf { it.durationMs }

    CollectionHeader(
        kind = "Playlist",
        title = detail.playlist.name,
        creator = "Your Library",
        creatorInitial = "R",
        meta = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}, ${formatCollectionDuration(totalDuration)}",
        coverUrl = coverUrl,
        coverSeed = detail.playlist.id,
        playing = playing,
        onPlay = onPlay,
        onShuffle = onShuffle,
        spotify = detail.playlist.sourcePlatform == "spotify",
        actions = {
            PlaylistActionIcon(Icons.Rounded.PersonAdd, "Add songs", onAddSongs)
            Box {
                PlaylistActionIcon(Icons.Rounded.MoreHoriz, "More playlist options") { optionsOpen = true }
                DropdownMenu(
                    expanded = optionsOpen,
                    onDismissRequest = { optionsOpen = false },
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(RevibeColors.SurfaceRaised),
                ) {
                    if (canPublish) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (published) "Edit Developer's Choice" else "Publish to Developer's Choice",
                                    style = RevibeType.label,
                                    color = RevibeColors.Accent,
                                )
                            },
                            onClick = { optionsOpen = false; onPublish() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Edit name & details", style = RevibeType.label, color = RevibeColors.TextPrimary) },
                        onClick = { optionsOpen = false; onRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete playlist", style = RevibeType.label, color = RevibeColors.Danger) },
                        onClick = { optionsOpen = false; onDelete() },
                    )
                }
            }
        },
        controls = {
            IconAction(
                Icons.Rounded.Search,
                contentDescription = "Search in playlist",
                onClick = onToggleSearch,
                size = 34.dp,
                iconSize = 20.dp,
                tint = if (searchOpen) RevibeColors.TextPrimary else RevibeColors.TextSecondary,
            )
            Box {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onSortOpen)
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
                    Icon(Icons.Rounded.Sort, contentDescription = null, tint = RevibeColors.TextPrimary, modifier = Modifier.size(16.dp))
                }
                DropdownMenu(
                    expanded = sortOpen,
                    onDismissRequest = onSortDismiss,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(RevibeColors.SurfaceRaised),
                ) {
                    PlaylistSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    option.label,
                                    style = RevibeType.label,
                                    color = if (option == sort) RevibeColors.Accent else RevibeColors.TextPrimary,
                                )
                            },
                            onClick = { onSortSelect(option) },
                        )
                    }
                }
            }
        },
        pills = {
            PlaylistPill("Add", Icons.Rounded.Add, onAddSongs)
            PlaylistPill("Name & details", Icons.Rounded.Edit, onRename)
        },
    )
}

@Composable
internal fun PlaylistActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    IconAction(
        icon = icon,
        contentDescription = description,
        onClick = onClick,
        size = 34.dp,
        iconSize = 20.dp,
        tint = RevibeColors.TextPrimary.copy(alpha = 0.72f),
        hoverTint = RevibeColors.TextPrimary,
    )
}

@Composable
internal fun PlaylistPill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .height(32.dp)
            .clip(CircleShape)
            .border(1.dp, RevibeColors.TextSecondary.copy(alpha = 0.65f), CircleShape)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = RevibeColors.TextPrimary, modifier = Modifier.size(16.dp))
        Text(
            text,
            style = RevibeType.caption.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = RevibeColors.TextPrimary,
        )
    }
}

@Composable
internal fun PlaylistSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search in playlist",
) {
    Row(
        modifier
            .width(320.dp)
            .height(34.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.22f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = RevibeColors.TextSecondary, modifier = Modifier.size(16.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = RevibeType.body.copy(fontSize = 13.sp, color = RevibeColors.TextPrimary),
            cursorBrush = SolidColor(RevibeColors.Accent),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(placeholder, style = RevibeType.body.copy(fontSize = 13.sp), color = RevibeColors.TextTertiary)
                    }
                    inner()
                }
            },
        )
        if (value.isNotEmpty()) {
            IconAction(
                Icons.Rounded.Close,
                contentDescription = "Clear playlist search",
                onClick = { onValueChange("") },
                size = 22.dp,
                iconSize = 14.dp,
            )
        }
    }
}

@Composable
internal fun PlaylistTableHeader(showAlbum: Boolean, showDate: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp).height(34.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "#",
            style = RevibeType.caption.copy(fontSize = 12.sp),
            color = RevibeColors.TextSecondary,
            modifier = Modifier.width(24.dp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.width(8.dp))
        Text("Title", style = RevibeType.caption.copy(fontSize = 12.sp), color = RevibeColors.TextSecondary, modifier = Modifier.weight(1f))
        if (showAlbum) {
            Text("Album", style = RevibeType.caption.copy(fontSize = 12.sp), color = RevibeColors.TextSecondary, modifier = Modifier.width(150.dp))
        }
        if (showDate) {
            Text("Date added", style = RevibeType.caption.copy(fontSize = 12.sp), color = RevibeColors.TextSecondary, modifier = Modifier.width(112.dp))
        }
        Box(Modifier.width(76.dp), contentAlignment = Alignment.CenterEnd) {
            Icon(Icons.Rounded.AccessTime, contentDescription = "Duration", tint = RevibeColors.TextSecondary, modifier = Modifier.size(16.dp))
        }
    }
    HDivider(Modifier.padding(horizontal = 24.dp), RevibeColors.OutlineSoft)
}

@Composable
internal fun PlaylistTrackRow(
    entry: PlaylistTrackEntry,
    index: Int,
    showAlbum: Boolean,
    showDate: Boolean,
    isCurrent: Boolean,
    isPlaying: Boolean,
    liked: Boolean,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onAddToQueue: () -> Unit,
    onPlayNext: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: () -> Unit,
    showGoToAlbum: Boolean = true,
    onRemove: (() -> Unit)? = null,
) {
    val track = entry.track
    var menuOpen by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background by animateColorAsState(
        if (hovered) Color.White.copy(alpha = 0.075f) else Color.Transparent,
        label = "playlistRowHover",
    )
    val actionAlpha by animateFloatAsState(if (hovered || menuOpen) 1f else 0f, label = "playlistRowActions")
    val showActions = hovered || menuOpen

    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(background)
                .hoverable(interaction)
                .clickable(interactionSource = interaction, indication = null, onClick = onPlay)
                .pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                when {
                    isCurrent && isPlaying -> Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = "Now playing",
                        tint = RevibeColors.Accent,
                        modifier = Modifier.size(17.dp),
                    )
                    hovered -> Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${track.title}",
                        tint = RevibeColors.TextPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    else -> Text(
                        index.toString(),
                        style = RevibeType.caption.copy(fontSize = 14.sp),
                        color = if (isCurrent) RevibeColors.Accent else RevibeColors.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Artwork(
                    url = track.artworkUrl ?: track.localPath,
                    modifier = Modifier.size(40.dp),
                    cornerRadius = 2.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = RevibeType.body.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
                        color = if (isCurrent) RevibeColors.Accent else RevibeColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track.artist,
                        style = RevibeType.body.copy(fontSize = 14.sp, lineHeight = 18.sp),
                        color = RevibeColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(2.dp))
                            .clickable { if (track.artistId != null) onOpenArtist() }
                            .pointerHoverIcon(if (track.artistId != null) PointerIcon.Hand else PointerIcon.Default),
                    )
                }
            }
            if (showAlbum) {
                Text(
                    track.album,
                    style = RevibeType.body.copy(fontSize = 14.sp),
                    color = RevibeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .width(150.dp)
                        .padding(end = 12.dp)
                        .clickable { if (track.albumId != null) onOpenAlbum() }
                        .pointerHoverIcon(if (track.albumId != null) PointerIcon.Hand else PointerIcon.Default),
                )
            }
            if (showDate) {
                Text(
                    if (entry.addedAt > 0) formatAddedDate(entry.addedAt) else "—",
                    style = RevibeType.body.copy(fontSize = 14.sp),
                    color = RevibeColors.TextSecondary,
                    maxLines = 1,
                    modifier = Modifier.width(112.dp),
                )
            }
            Box(Modifier.width(76.dp), contentAlignment = Alignment.CenterEnd) {
                if (showActions) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .background(background)
                            .alpha(actionAlpha),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End,
                    ) {
                        IconAction(
                            Icons.Rounded.Favorite,
                            contentDescription = if (liked) "Remove from Liked Songs" else "Save to Liked Songs",
                            onClick = onToggleLike,
                            size = 28.dp,
                            iconSize = 16.dp,
                            tint = if (liked) RevibeColors.Accent else RevibeColors.TextSecondary,
                        )
                        Box {
                            IconAction(
                                Icons.Rounded.MoreHoriz,
                                contentDescription = "More options",
                                onClick = { menuOpen = true },
                                size = 28.dp,
                                iconSize = 18.dp,
                                tint = RevibeColors.TextSecondary,
                            )
                            TrackMenu(
                                expanded = menuOpen,
                                onDismiss = { menuOpen = false },
                                liked = liked,
                                showGoToAlbum = showGoToAlbum && track.albumId != null,
                                showGoToArtist = track.artistId != null,
                                onToggleLike = { menuOpen = false; onToggleLike() },
                                onAddToQueue = { menuOpen = false; onAddToQueue() },
                                onPlayNext = { menuOpen = false; onPlayNext() },
                                onAddToPlaylist = { menuOpen = false; onAddToPlaylist() },
                                onOpenAlbum = { menuOpen = false; onOpenAlbum() },
                                onOpenArtist = { menuOpen = false; onOpenArtist() },
                                onRemove = onRemove?.let { remove -> { menuOpen = false; remove() } },
                            )
                        }
                    }
                } else {
                    Text(
                        formatDuration(track.durationMs),
                        style = RevibeType.caption.copy(fontSize = 14.sp),
                        color = RevibeColors.TextSecondary,
                    )
                }
            }
        }
    }
}

internal fun formatCollectionDuration(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes >= 60 -> "${minutes / 60} hr ${minutes % 60} min"
        minutes > 0 -> "$minutes min"
        else -> "0 min"
    }
}

private enum class LikedSort(val label: String) {
    RECENT("Recently added"),
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
}

@Composable
fun LikedScreen(vm: AppViewModel) {
    val state by vm.playerState.collectAsState()
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(LikedSort.RECENT) }
    var sortOpen by remember { mutableStateOf(false) }

    val tracks = vm.likedTracks
    val visible = remember(tracks, query, sort) {
        val filtered = if (query.isBlank()) {
            tracks
        } else {
            tracks.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true) ||
                    it.album.contains(query, ignoreCase = true)
            }
        }
        when (sort) {
            LikedSort.RECENT -> filtered
            LikedSort.TITLE -> filtered.sortedBy { it.title.lowercase() }
            LikedSort.ARTIST -> filtered.sortedBy { it.artist.lowercase() }
            LikedSort.ALBUM -> filtered.sortedBy { it.album.lowercase() }
        }
    }
    val isCurrentLiked = vm.playingPlaylistId == null &&
        vm.playingAlbumId == null &&
        state.contextName == "Liked Songs" &&
        state.current != null
    val totalDuration = tracks.sumOf { it.durationMs }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showAlbum = maxWidth >= 620.dp
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 36.dp),
        ) {
            item("liked-header") {
                CollectionHeader(
                    kind = "Playlist",
                    title = "Liked Songs",
                    creator = "Your Library",
                    creatorInitial = "R",
                    meta = "${tracks.size} ${if (tracks.size == 1) "song" else "songs"}, ${formatCollectionDuration(totalDuration)}",
                    coverUrl = null,
                    coverSeed = "liked-songs",
                    playing = isCurrentLiked && state.isPlaying,
                    onPlay = { if (isCurrentLiked) vm.togglePlayPause() else vm.playLiked() },
                    onShuffle = { vm.playLiked(shuffled = true) },
                    fallbackTint = Color(0xFF8B5CF6),
                    coverBrush = Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFFEC4899))),
                    coverPlaceholder = {
                        Icon(
                            Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = RevibeColors.OnAccent,
                            modifier = Modifier.size(72.dp),
                        )
                    },
                    controls = {
                        IconAction(
                            Icons.Rounded.Search,
                            contentDescription = "Search in Liked Songs",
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
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(RevibeColors.SurfaceRaised),
                            ) {
                                LikedSort.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                option.label,
                                                style = RevibeType.label,
                                                color = if (option == sort) RevibeColors.Accent else RevibeColors.TextPrimary,
                                            )
                                        },
                                        onClick = { sort = option; sortOpen = false },
                                    )
                                }
                            }
                        }
                    },
                )
            }
            if (searchOpen) {
                item("liked-search") {
                    PlaylistSearchField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                        placeholder = "Search in Liked Songs",
                    )
                }
            }
            if (tracks.isEmpty()) {
                item("liked-empty") {
                    EmptyState(
                        title = "No liked songs yet",
                        message = "Tap the heart on any track and it will appear here.",
                        action = "Find music",
                        onAction = { vm.openSearch() },
                    )
                }
            } else {
                item("liked-table-header") {
                    PlaylistTableHeader(showAlbum = showAlbum, showDate = false)
                }
                if (visible.isEmpty()) {
                    item("liked-no-matches") {
                        Text(
                            "No songs match \"$query\" in Liked Songs.",
                            style = RevibeType.body,
                            color = RevibeColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                        )
                    }
                }
                itemsIndexed(visible, key = { _, track -> track.id }) { index, track ->
                    PlaylistTrackRow(
                        entry = PlaylistTrackEntry(
                            track = track,
                            addedAt = 0L,
                            entryId = track.id,
                            position = index + 1,
                        ),
                        index = index + 1,
                        showAlbum = showAlbum,
                        showDate = false,
                        isCurrent = state.current?.id == track.id,
                        isPlaying = state.isPlaying,
                        liked = true,
                        onPlay = { vm.play(track, vm.likedTracks, "Liked Songs") },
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

@Composable
fun DetailSkeleton() {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Row {
            SkeletonBlock(Modifier.size(196.dp))
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SkeletonBlock(Modifier.width(60.dp).height(11.dp))
                SkeletonBlock(Modifier.width(320.dp).height(34.dp))
                SkeletonBlock(Modifier.width(180.dp).height(13.dp))
                Spacer(Modifier.height(10.dp))
                SkeletonBlock(Modifier.width(150.dp).height(38.dp))
            }
        }
        Spacer(Modifier.height(30.dp))
        repeat(7) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(Modifier.width(20.dp).height(11.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    SkeletonBlock(Modifier.width(200.dp).height(12.dp))
                    Spacer(Modifier.height(6.dp))
                    SkeletonBlock(Modifier.width(130.dp).height(10.dp))
                }
                SkeletonBlock(Modifier.width(36.dp).height(10.dp))
            }
        }
    }
}
