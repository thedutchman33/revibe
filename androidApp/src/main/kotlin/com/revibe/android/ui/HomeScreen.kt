package com.revibe.android.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.account.AccountState
import com.revibe.developers.DeveloperChoicePlaylist
import com.revibe.library.PlaylistRecency
import com.revibe.library.RecentAlbums
import com.revibe.library.RecentPlaylists
import com.revibe.model.PlayedPlaylist
import com.revibe.ui.AppViewModel
import com.revibe.ui.HomeCategory
import com.revibe.ui.MediaItem
import com.revibe.update.UpdatePhase
import com.revibe.update.UpdateState
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import java.time.LocalTime
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val REELHOUSE_URL = "https://reelhouse.me/"
private val BrandRed = Color(0xFFFF4D4D)
private const val HEADER_SWAP_MILLIS = 5_000L

@Composable
fun HomeScreen(vm: AppViewModel) {
    val account by vm.accountState.collectAsStateSafe()
    val update by vm.updateState.collectAsStateSafe()
    val developerChoice by vm.developerChoice.collectAsStateSafe()
    val shelves = if (vm.homeCategory == HomeCategory.ALL) vm.shelves else vm.categoryShelves
    val loading = if (vm.homeCategory == HomeCategory.ALL) vm.homeLoading else vm.categoryLoading
    val error = if (vm.homeCategory == HomeCategory.ALL) vm.homeError else vm.categoryError

    // The home header alternates between the time-of-day greeting and the
    // REELHOUSE link every five seconds.
    var showExplore by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(HEADER_SWAP_MILLIS)
            showExplore = !showExplore
        }
    }
    val uriHandler = LocalUriHandler.current
    val headerStyle = RevibeType.heading.copy(fontSize = 26.sp)

    // Match desktop: library order for unplayed playlists, newest play first for
    // played ones, then cap the home grid at six cards.
    val libraryPlaylists = remember(vm.playlists, vm.recentlyPlayedPlaylists) {
        PlaylistRecency.order(vm.playlists, vm.recentlyPlayedPlaylists).take(6)
    }
    val recentItems = remember(
        vm.recentHistory,
        vm.recentTracks,
        vm.recentlyPlayedPlaylists,
        vm.playlists,
        vm.playlistCollageArtworks,
    ) {
        buildRecentItems(vm)
    }
    val hasContent = libraryPlaylists.isNotEmpty() ||
        recentItems.isNotEmpty() ||
        developerChoice.isNotEmpty() ||
        vm.indiaHits != null ||
        vm.mixedForYou != null ||
        vm.personalShelves.isNotEmpty() ||
        shelves.isNotEmpty()

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding()) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(RevibeColors.SurfaceRaised)
                        .clickable { vm.openAccount() },
                    contentAlignment = Alignment.Center,
                ) {
                    val initials = (account as? AccountState.SignedIn)?.user?.initials
                    if (initials != null) {
                        Text(
                            initials,
                            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                            color = RevibeColors.TextPrimary,
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Person,
                            contentDescription = "Profile",
                            tint = RevibeColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Crossfade(
                        targetState = showExplore,
                        animationSpec = tween(durationMillis = 350),
                        label = "home-header",
                    ) { explore ->
                        if (explore) {
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(color = RevibeColors.TextPrimary)) {
                                        append("Explore ")
                                    }
                                    withStyle(SpanStyle(color = BrandRed)) {
                                        append("REELHOUSE")
                                    }
                                },
                                style = headerStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable {
                                    runCatching { uriHandler.openUri(REELHOUSE_URL) }
                                },
                            )
                        } else {
                            Text(
                                greeting(),
                                style = headerStyle,
                                color = RevibeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                when (update.phase) {
                    UpdatePhase.AVAILABLE,
                    UpdatePhase.DOWNLOADING,
                    UpdatePhase.VERIFYING,
                    UpdatePhase.INSTALLING,
                    UpdatePhase.ERROR,
                    -> UpdateControl(
                        state = update,
                        onInstall = vm::installUpdate,
                        onRetry = vm::retryUpdate,
                    )
                    else -> Unit
                }
            }
        }

        item {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(HomeCategory.entries) { category ->
                    Chip(category.label, vm.homeCategory == category) { vm.selectHomeCategory(category) }
                }
            }
        }

        if (loading && !hasContent) {
            item { HomeLoadingPlaceholder() }
        }
        if (error != null && !loading) {
            item {
                EmptyState(
                    "Couldn't load your home",
                    error,
                    actionLabel = "Retry",
                    onAction = { vm.refreshHome() },
                )
            }
        }

        if (vm.homeCategory == HomeCategory.ALL) {
            if (libraryPlaylists.isNotEmpty()) {
                item { LibraryPlaylistsSection(vm, libraryPlaylists) }
            }

            if (recentItems.isNotEmpty()) {
                item {
                    Column {
                        SectionHeader(
                            "Recently played",
                            subtitle = "Songs, playlists and albums, most recent first",
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(recentItems, key = { it.key }) { item ->
                                RecentCard(item, vm)
                            }
                        }
                    }
                }
            }

            // Mandated order: Recently played → Developer's Choice → India's biggest hits.
            if (developerChoice.isNotEmpty()) {
                item(key = "developers-choice") {
                    DeveloperChoiceShelf(vm, developerChoice)
                }
            }

            vm.mixedForYou?.let { shelf ->
                item(key = "mixed-for-you") {
                    MediaShelf(shelf, vm) { openMediaItem(vm, it) }
                }
            }
            vm.indiaHits?.let { shelf ->
                item(key = "india-biggest-hits") {
                    MediaShelf(shelf, vm) { openMediaItem(vm, it) }
                }
            }
            items(vm.personalShelves, key = { it.id }) { shelf ->
                MediaShelf(shelf, vm) { openMediaItem(vm, it) }
            }
            items(shelves, key = { it.id }) { shelf ->
                MediaShelf(shelf, vm) { openMediaItem(vm, it) }
            }

            if (!loading && !hasContent && error == null) {
                item {
                    EmptyState(
                        "Nothing here yet",
                        "Play a few songs and ReVibe will start building your home.",
                        actionLabel = "Search music",
                        onAction = { vm.openSearch() },
                    )
                }
            }
        } else {
            item {
                SectionHeader(
                    vm.homeCategory.label,
                    subtitle = "Fresh picks from the catalog",
                )
            }
            items(shelves, key = { it.id }) { shelf ->
                MediaShelf(shelf, vm) { openMediaItem(vm, it) }
            }
            if (!loading && error == null && shelves.isEmpty()) {
                item {
                    EmptyState(
                        "No ${vm.homeCategory.label} picks yet",
                        "The catalog returned nothing for that filter. Try another one.",
                        actionLabel = "Back to All",
                        onAction = { vm.selectHomeCategory(HomeCategory.ALL) },
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun DeveloperChoiceShelf(vm: AppViewModel, playlists: List<DeveloperChoicePlaylist>) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        SectionHeader(
            "Developer's Choice",
            subtitle = "Playlists handpicked by the Revibe team",
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(playlists, key = { it.id }) { publication ->
                Column(
                    Modifier
                        .width(150.dp)
                        .clickable { vm.openDeveloperChoice(publication.id) },
                ) {
                    RevibeArtworkFill(
                        url = publication.artwork,
                        loader = vm.artworkLoader,
                        modifier = Modifier.size(150.dp),
                        cornerRadius = 6.dp,
                        placeholderSeed = publication.id,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        publication.title,
                        style = RevibeType.title.copy(fontSize = 14.sp, lineHeight = 18.sp),
                        color = RevibeColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        publication.description.ifBlank {
                            if (publication.trackCount == 1) "Playlist · 1 song" else "Playlist · ${publication.trackCount} songs"
                        },
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateControl(
    state: UpdateState,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
) {
    if (state.phase == UpdatePhase.ERROR && state.available == null) return
    val label = when (state.phase) {
        UpdatePhase.AVAILABLE -> "Update"
        UpdatePhase.DOWNLOADING -> state.progress
            ?.let { "${(it * 100).roundToInt()}%" }
            ?: "Updating"
        UpdatePhase.VERIFYING -> "Verifying"
        UpdatePhase.INSTALLING -> "Installing"
        UpdatePhase.ERROR -> "Retry"
        else -> return
    }
    val actionable = state.phase == UpdatePhase.AVAILABLE || state.phase == UpdatePhase.ERROR
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (actionable) RevibeColors.Accent else RevibeColors.SurfaceRaised)
            .clickable(enabled = actionable) {
                if (state.phase == UpdatePhase.ERROR) onRetry() else onInstall()
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
            color = if (actionable) RevibeColors.OnAccent else RevibeColors.TextSecondary,
            maxLines = 1,
        )
    }
}

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..20 -> "Good evening"
    else -> "Welcome back"
}

private fun openMediaItem(vm: AppViewModel, item: MediaItem) {
    val album = item.album
    val artist = item.artist
    val track = item.track
    when {
        album != null -> vm.openAlbum(album)
        artist != null -> vm.openArtist(artist.id)
        track != null -> vm.play(track, listOf(track), "Home")
    }
}

@Composable
private fun LibraryPlaylistsSection(vm: AppViewModel, playlists: List<PlayedPlaylist>) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        playlists.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { played ->
                    PlaylistTile(played, vm, Modifier.weight(1f))
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PlaylistTile(played: PlayedPlaylist, vm: AppViewModel, modifier: Modifier) {
    val playlist = played.playlist
    Row(
        modifier
            .height(56.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(RevibeColors.SurfaceRaised)
            .clickable { vm.openPlaylist(playlist.id) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistArtwork(
            playlist = playlist,
            vm = vm,
            modifier = Modifier.size(56.dp),
            cornerRadius = 0.dp,
        )
        Text(
            playlist.name,
            style = RevibeType.label.copy(fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp),
            color = RevibeColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
    }
}

private data class HomeRecentItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String? = null,
    val playedAt: Long,
    val playlist: com.revibe.model.Playlist? = null,
    val albumId: String? = null,
    val onClick: () -> Unit,
    val onRemove: (() -> Unit)? = null,
)

private fun buildRecentItems(vm: AppViewModel): List<HomeRecentItem> {
    val songs = if (vm.recentHistory.isNotEmpty()) {
        vm.recentHistory.map { it.track to it.playedAt }
    } else {
        vm.recentTracks.mapIndexed { index, track -> track to (Long.MAX_VALUE - index) }
    }
    val items = mutableListOf<HomeRecentItem>()
    songs.take(10).forEach { (track, playedAt) ->
        items += HomeRecentItem(
            key = "song:${track.id}",
            title = track.title,
            subtitle = "Song · ${track.artist}",
            imageUrl = track.artworkUrl,
            playedAt = playedAt,
            onClick = { vm.playRecentFromSearch(track) },
            onRemove = { vm.removeRecentSong(track.id) },
        )
    }

    RecentAlbums.from(vm.recentHistory, limit = 6).forEach { recent ->
        // Album detail uses the release cover, so the home card must use it too.
        items += HomeRecentItem(
            key = "album:${recent.album.id}",
            title = recent.album.title,
            subtitle = "Album · ${recent.album.artist}",
            imageUrl = recent.album.artworkUrl,
            playedAt = recent.playedAt,
            albumId = recent.album.id,
            onClick = { vm.openAlbum(recent.album) },
            onRemove = { vm.removeRecentAlbum(recent.album.id) },
        )
    }

    RecentPlaylists.from(vm.playlists, vm.recentlyPlayedPlaylists, vm.recentHistory).forEach { played ->
        // Take the current library row so a custom cover change is reflected here.
        val playlist = vm.playlists.firstOrNull { it.id == played.playlist.id } ?: played.playlist
        items += HomeRecentItem(
            key = "playlist:${playlist.id}",
            title = playlist.name,
            subtitle = "Playlist · ${playlist.trackCount} ${if (playlist.trackCount == 1) "song" else "songs"}",
            playedAt = played.playedAt,
            playlist = playlist,
            onClick = { vm.openPlaylist(playlist.id) },
            onRemove = { vm.removeRecentPlaylist(playlist.id) },
        )
    }

    return items
        .distinctBy { it.key }
        .sortedByDescending { it.playedAt }
        .take(18)
}

@Composable
private fun RecentCard(item: HomeRecentItem, vm: AppViewModel) {
    Column(Modifier.width(140.dp).clickable(onClick = item.onClick)) {
        RecentArtwork(item, vm)
        Spacer(Modifier.height(6.dp))
        Text(
            item.title,
            style = RevibeType.label.copy(fontWeight = FontWeight.SemiBold),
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
private fun RecentArtwork(item: HomeRecentItem, vm: AppViewModel) {
    // The history row only has the played track's thumbnail; fetch the release
    // cover by album id so every album card matches its album detail page.
    LaunchedEffect(item.albumId) {
        item.albumId?.let(vm::ensureAlbumArtwork)
    }
    val playlist = item.playlist
    Box(Modifier.size(140.dp)) {
        if (playlist != null) {
            PlaylistArtwork(
                playlist = playlist,
                vm = vm,
                modifier = Modifier.size(140.dp),
                cornerRadius = 6.dp,
            )
        } else {
            val imageUrl = item.albumId?.let(vm::albumArtwork) ?: item.imageUrl
            RevibeArtworkFill(
                imageUrl,
                vm.artworkLoader,
                Modifier.size(140.dp),
                cornerRadius = 6.dp,
                placeholderSeed = item.title,
            )
        }
        item.onRemove?.let { remove ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f))
                    .clickable(onClick = remove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Remove from recently played",
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeLoadingPlaceholder() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(3) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(132.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(RevibeColors.SurfaceRaised),
                    )
                }
            }
        }
    }
}
