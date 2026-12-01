@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ComposeUIViewController
import com.revibe.AppGraph
import com.revibe.createIosGraph
import com.revibe.model.formatDuration
import com.revibe.ui.components.Artwork
import com.revibe.ui.components.IconAction
import com.revibe.ui.components.LocalArtworkLoader
import com.revibe.ui.components.SeekBar
import com.revibe.ui.screens.AccountScreen
import com.revibe.ui.screens.AlbumScreen
import com.revibe.ui.screens.ArtistScreen
import com.revibe.ui.screens.HomeScreen
import com.revibe.ui.screens.LibraryScreen
import com.revibe.ui.screens.LikedScreen
import com.revibe.ui.screens.LocalScreen
import com.revibe.ui.screens.PlaylistScreen
import com.revibe.ui.screens.SearchScreen
import com.revibe.ui.screens.SettingsScreen
import com.revibe.ui.theme.LocalAccent
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeTheme
import com.revibe.ui.theme.RevibeType
import platform.UIKit.UIViewController

private var graphHolder: AppGraph? = null
private var viewModelHolder: AppViewModel? = null

/**
 * Entry point used by the SwiftUI host. One graph and one view model live for
 * the lifetime of the process, mirroring the desktop application.
 */
fun MainViewController(): UIViewController {
    val graph = graphHolder ?: createIosGraph().also { graphHolder = it }
    val vm = viewModelHolder ?: AppViewModel(graph).also { viewModelHolder = it }
    return ComposeUIViewController { IosApp(vm) }
}

@Composable
private fun IosApp(vm: AppViewModel) {
    val accent = vm.accent
    val player by vm.playerState.collectAsState()

    CompositionLocalProvider(
        LocalArtworkLoader provides vm.artworkLoader,
        LocalAccent provides accent,
    ) {
        RevibeTheme {
            Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    val topLevel = vm.route.isTopLevel()
                    if (!topLevel) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconAction(
                                Icons.Rounded.ArrowBack,
                                contentDescription = "Back",
                                onClick = vm::goBack,
                                size = 40.dp,
                                iconSize = 22.dp,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                routeTitle(vm.route),
                                style = RevibeType.heading,
                                color = RevibeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (vm.route) {
                            Route.Home -> HomeScreen(vm)
                            Route.Search -> SearchScreen(vm)
                            Route.Library -> LibraryScreen(vm)
                            Route.Liked -> LikedScreen(vm)
                            Route.Local -> LocalScreen(vm)
                            Route.Settings -> SettingsScreen(vm)
                            Route.Account -> AccountScreen(vm)
                            Route.SpotifyAccount -> com.revibe.ui.screens.SpotifyAccountScreen(vm)
                            is Route.AlbumRoute -> AlbumScreen(vm)
                            is Route.ArtistRoute -> ArtistScreen(vm)
                            is Route.PlaylistRoute -> PlaylistScreen(vm)
                        }
                    }

                    if (player.current != null) {
                        MiniPlayer(vm, onClick = { vm.nowPlayingExpanded = true })
                    }
                    if (vm.route.isTopLevel()) {
                        BottomBar(vm)
                    }
                }

                if (vm.nowPlayingExpanded && player.current != null) {
                    FullPlayer(vm)
                }
            }
        }
    }
}

private fun Route.isTopLevel(): Boolean =
    this == Route.Home || this == Route.Search || this == Route.Library || this == Route.Settings

private fun routeTitle(route: Route): String = when (route) {
    Route.Home -> "Home"
    Route.Search -> "Search"
    Route.Library -> "Your Library"
    Route.Liked -> "Liked Songs"
    Route.Local -> "Local Files"
    Route.Settings -> "Settings"
    Route.Account -> "Account"
    Route.SpotifyAccount -> "Spotify import"
    is Route.AlbumRoute -> "Album"
    is Route.ArtistRoute -> "Artist"
    is Route.PlaylistRoute -> "Playlist"
}

@Composable
private fun BottomBar(vm: AppViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .background(RevibeColors.Surface)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BottomItem("Home", Icons.Rounded.Home, vm.route == Route.Home) { vm.openHome() }
        BottomItem("Search", Icons.Rounded.Search, vm.route == Route.Search) { vm.openSearch() }
        BottomItem("Library", Icons.Rounded.LibraryMusic, vm.route == Route.Library) {
            vm.navigate(Route.Library)
        }
        BottomItem("Settings", Icons.Rounded.Settings, vm.route == Route.Settings) { vm.openSettings() }
    }
}

@Composable
private fun BottomItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) RevibeColors.TextPrimary else RevibeColors.TextTertiary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = RevibeType.caption.copy(fontSize = 10.sp),
            color = if (selected) RevibeColors.TextPrimary else RevibeColors.TextTertiary,
        )
    }
}

@Composable
private fun MiniPlayer(vm: AppViewModel, onClick: () -> Unit) {
    val state by vm.playerState.collectAsState()
    val track = state.current ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(RevibeColors.SurfaceRaised)
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = track.artworkUrl ?: track.localPath,
            modifier = Modifier.size(44.dp),
            cornerRadius = 6.dp,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = RevibeType.bodyStrong,
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconAction(
            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (state.isPlaying) "Pause" else "Play",
            onClick = vm::togglePlayPause,
            size = 40.dp,
            iconSize = 22.dp,
            tint = RevibeColors.TextPrimary,
        )
        IconAction(
            Icons.Rounded.SkipNext,
            contentDescription = "Next",
            onClick = vm::nextTrack,
            size = 40.dp,
            iconSize = 22.dp,
            tint = RevibeColors.TextPrimary,
        )
    }
}

@Composable
private fun FullPlayer(vm: AppViewModel) {
    val state by vm.playerState.collectAsState()
    val track = state.current ?: return
    val fraction = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(RevibeColors.Base)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(
                Icons.Rounded.ArrowBack,
                contentDescription = "Close player",
                onClick = { vm.nowPlayingExpanded = false },
                size = 40.dp,
                iconSize = 22.dp,
            )
            Spacer(Modifier.weight(1f))
            Text("Now playing", style = RevibeType.caption, color = RevibeColors.TextSecondary)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(40.dp))
        }
        Spacer(Modifier.height(20.dp))
        Artwork(
            url = track.artworkUrl ?: track.localPath,
            modifier = Modifier.fillMaxWidth(0.82f),
            cornerRadius = 12.dp,
        )
        Spacer(Modifier.height(22.dp))
        Text(
            track.title,
            style = RevibeType.heading.copy(fontSize = 22.sp),
            color = RevibeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            track.artist,
            style = RevibeType.body,
            color = RevibeColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatDuration(state.positionMs), style = RevibeType.caption, color = RevibeColors.TextTertiary)
            SeekBar(fraction, { vm.seekToFraction(it) }, Modifier.weight(1f).padding(horizontal = 10.dp), enabled = state.durationMs > 0)
            Text(formatDuration(state.durationMs), style = RevibeType.caption, color = RevibeColors.TextTertiary)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(
                Icons.Rounded.SkipPrevious,
                contentDescription = "Previous",
                onClick = vm::previousTrack,
                size = 48.dp,
                iconSize = 26.dp,
                tint = RevibeColors.TextPrimary,
            )
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(RevibeColors.TextPrimary).clickable { vm.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = RevibeColors.Base,
                    modifier = Modifier.size(30.dp),
                )
            }
            IconAction(
                Icons.Rounded.SkipNext,
                contentDescription = "Next",
                onClick = vm::nextTrack,
                size = 48.dp,
                iconSize = 26.dp,
                tint = RevibeColors.TextPrimary,
            )
        }
        Spacer(Modifier.height(14.dp))
        val lyrics = vm.lyrics
        var showLyrics by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                "Queue",
                style = RevibeType.caption,
                color = if (!showLyrics) RevibeColors.TextPrimary else RevibeColors.TextTertiary,
                modifier = Modifier.clickable { showLyrics = false },
            )
            Text(
                "Lyrics",
                style = RevibeType.caption,
                color = if (showLyrics) RevibeColors.TextPrimary else RevibeColors.TextTertiary,
                modifier = Modifier.clickable { showLyrics = true },
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (state.entries.isEmpty()) "" else "${state.index + 1} of ${state.entries.size}",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
        Spacer(Modifier.height(6.dp))
        if (showLyrics) {
            if (lyrics == null || lyrics.isEmpty) {
                Text(
                    if (vm.lyricsLoading) "Loading lyrics…" else "No lyrics for this track.",
                    style = RevibeType.body,
                    color = RevibeColors.TextSecondary,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                )
            } else {
                val currentIndex = lyrics.lines.indexOfLast {
                    it.timeMs + vm.lyricsOffsetMs <= state.positionMs
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(lyrics.lines.size) { index ->
                        val line = lyrics.lines[index]
                        Text(
                            line.text.ifBlank { " " },
                            style = if (index == currentIndex) RevibeType.bodyStrong else RevibeType.body,
                            color = if (index == currentIndex) RevibeColors.Accent else RevibeColors.TextSecondary,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        )
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(state.entries.size) { index ->
                    val entry = state.entries[index]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { vm.playQueueAt(index) }
                            .padding(vertical = 7.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(
                            url = entry.track.artworkUrl ?: entry.track.localPath,
                            modifier = Modifier.size(34.dp),
                            cornerRadius = 4.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.track.title,
                                style = RevibeType.body,
                                color = if (index == state.index) RevibeColors.Accent else RevibeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                entry.track.artist,
                                style = RevibeType.caption,
                                color = RevibeColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
