package com.revibe.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.image.artworkMaterialColors
import com.revibe.lyrics.Lyrics
import com.revibe.model.Track
import com.revibe.model.formatDuration
import com.revibe.playback.AutoplayState
import com.revibe.playback.RepeatMode
import com.revibe.ui.AppViewModel
import com.revibe.ui.Route
import com.revibe.ui.components.LyricsAutoScroll
import com.revibe.update.UpdatePhase
import com.revibe.update.UpdateState
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeTheme
import com.revibe.ui.theme.RevibeType
import kotlinx.coroutines.delay

@Composable
fun RevibeAndroidApp(vm: AppViewModel) {
    val update by vm.updateState.collectAsState()
    when {
        // The cached policy is read milliseconds after start; showing the shell
        // here would let a blocked install reach the app for a frame.
        !update.policyLoaded -> RevibeTheme {
            Box(Modifier.fillMaxSize().background(RevibeColors.Base))
        }
        update.requiredMinimumVersionCode != null -> RevibeTheme {
            MandatoryUpdateScreen(vm, update)
        }
        else -> RevibeAndroidAppContent(vm)
    }
}

@Composable
private fun RevibeAndroidAppContent(vm: AppViewModel) {
    RevibeTheme {
        val player by vm.playerState.collectAsState()
        var playerOpen by remember { mutableStateOf(false) }
        var queueOpen by remember { mutableStateOf(false) }
        var lyricsOpen by remember { mutableStateOf(false) }
        var createMenuOpen by remember { mutableStateOf(false) }
        var namingPlaylist by remember { mutableStateOf(false) }
        var sleepTimerMinutes by remember { mutableIntStateOf(0) }
        var sleepTimerDeadline by remember { mutableStateOf<Long?>(null) }

        LaunchedEffect(sleepTimerDeadline) {
            val deadline = sleepTimerDeadline ?: return@LaunchedEffect
            delay((deadline - System.currentTimeMillis()).coerceAtLeast(0L))
            if (vm.playerState.value.isPlaying) vm.togglePlayPause()
            sleepTimerDeadline = null
            sleepTimerMinutes = 0
            vm.showToast("Sleep timer ended")
        }

        LaunchedEffect(player.error) {
            player.error?.let(vm::showToast)
        }

        BackHandler(enabled = queueOpen) { queueOpen = false }
        BackHandler(enabled = lyricsOpen) { lyricsOpen = false }
        BackHandler(enabled = playerOpen && !queueOpen && !lyricsOpen) { playerOpen = false }
        BackHandler(enabled = vm.backStack.isNotEmpty() && !playerOpen && !queueOpen && !lyricsOpen) { vm.goBack() }

        Box(Modifier.fillMaxSize().background(RevibeColors.Base)) {
            Scaffold(
                containerColor = RevibeColors.Base,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    Column(Modifier.background(RevibeColors.Base)) {
                        if (player.current != null && !playerOpen) {
                            MiniPlayer(vm, onOpen = { playerOpen = true })
                        }
                        BottomNavigation(vm)
                    }
                },
            ) { innerPadding ->
                Box(Modifier.fillMaxSize().padding(innerPadding)) {
                    Crossfade(targetState = vm.route, label = "route") { route ->
                        when (route) {
                            Route.Home -> HomeScreen(vm)
                            Route.Search -> SearchScreen(vm)
                            Route.Library -> LibraryScreen(vm, onCreatePlaylist = { createMenuOpen = true })
                            Route.Liked -> LikedScreen(vm)
                            Route.Local -> LocalScreen(vm)
                            Route.Settings -> SettingsScreen(vm)
                            Route.Account -> AccountScreen(vm)
                            Route.SpotifyAccount -> SpotifyAccountScreen(vm)
                            is Route.AlbumRoute -> AlbumScreen(vm)
                            is Route.ArtistRoute -> ArtistScreen(vm)
                            is Route.PlaylistRoute -> PlaylistScreen(vm)
                            is Route.DeveloperChoiceRoute -> DeveloperChoiceScreen(vm)
                            Route.Admin -> AdminScreen(vm)
                        }
                    }
                }
            }

            if (player.current != null) {
                AnimatedVisibility(
                    visible = playerOpen,
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                ) {
                    FullPlayer(
                        vm = vm,
                        onClose = { playerOpen = false },
                        onQueue = { queueOpen = !queueOpen },
                        onLyrics = { lyricsOpen = !lyricsOpen },
                        sleepTimerMinutes = sleepTimerMinutes,
                        onSleepTimer = { minutes ->
                            sleepTimerMinutes = minutes
                            sleepTimerDeadline = if (minutes > 0) {
                                System.currentTimeMillis() + minutes * 60_000L
                            } else {
                                null
                            }
                        },
                    )
                }
            }

            AnimatedVisibility(visible = queueOpen) {
                QueueScreen(vm, onClose = { queueOpen = false })
            }
            AnimatedVisibility(visible = lyricsOpen) {
                LyricsScreen(vm, onClose = { lyricsOpen = false })
            }

            if (vm.showAuthModal) {
                AuthSheet(vm)
            }
            if (vm.passwordResetReady) {
                SetNewPasswordDialog(vm)
            }
            if (createMenuOpen || vm.showCreatePlaylist) {
                CreatePlaylistOptionsDialog(
                    onCreate = {
                        createMenuOpen = false
                        vm.showCreatePlaylist = false
                        namingPlaylist = true
                    },
                    onDismiss = {
                        createMenuOpen = false
                        vm.showCreatePlaylist = false
                    },
                )
            }
            if (namingPlaylist) {
                CreatePlaylistDialog(
                    onCreate = { name ->
                        vm.createPlaylist(name)
                        namingPlaylist = false
                    },
                    onDismiss = { namingPlaylist = false },
                )
            }
            val update by vm.updateState.collectAsState()
            // Non-mandatory releases use the persistent Home "Update" button.
            // Only a required update still interrupts the user with a dialog.
            if (update.phase == UpdatePhase.AVAILABLE && update.notify && update.available?.mandatory == true) {
                UpdateAvailableDialog(
                    version = update.available?.version.orEmpty(),
                    notes = update.available?.releaseNotes.orEmpty(),
                    mandatory = update.available?.mandatory == true,
                    busy = update.isBusy,
                    onInstall = { vm.installUpdate() },
                    onLater = { vm.remindUpdateLater() },
                )
            }
            LaunchedEffect(update.phase, update.message) {
                if (update.phase == UpdatePhase.ERROR && update.notify) {
                    vm.showToast(update.message ?: "The update could not be installed.")
                }
            }

            vm.addToPlaylistTrack?.let { track ->
                AddToPlaylistDialog(vm, track, onClose = { vm.addToPlaylistTrack = null })
            }

            val toast = vm.toast
            AnimatedVisibility(
                visible = toast != null,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 150.dp),
            ) {
                Box(
                    Modifier
                        .padding(horizontal = 24.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF2A2A2A))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(toast.orEmpty(), style = RevibeType.caption, color = RevibeColors.TextPrimary)
                }
            }
        }
    }
}

private data class BottomNavItem(
    val label: String,
    val target: Route,
    val glyph: NavGlyph,
)

@Composable
private fun BottomNavigation(vm: AppViewModel) {
    val route = vm.route
    val items = listOf(
        BottomNavItem("Home", Route.Home, glyph = NavGlyph.HOME),
        BottomNavItem("Search", Route.Search, glyph = NavGlyph.SEARCH),
        BottomNavItem("Your Library", Route.Library, glyph = NavGlyph.LIBRARY),
        BottomNavItem("Spotify", Route.SpotifyAccount, glyph = NavGlyph.SPOTIFY),
        BottomNavItem("Settings", Route.Settings, glyph = NavGlyph.SETTINGS),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(RevibeColors.Base)
            .navigationBarsPadding()
            .height(62.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val label = item.label
            val target = item.target
            val interaction = remember { MutableInteractionSource() }
            val selected = when (target) {
                Route.Home -> route == Route.Home
                Route.Search -> route == Route.Search
                Route.Library -> route == Route.Library || route == Route.Liked || route == Route.Local ||
                    route is Route.PlaylistRoute
                Route.SpotifyAccount -> route == Route.SpotifyAccount
                else -> route == Route.Settings || route == Route.Account
            }
            Column(
                Modifier
                    .weight(1f)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                    ) {
                        if (route != target) {
                            if (target == Route.SpotifyAccount) {
                                vm.beginSpotifyAccountImport()
                            } else {
                                vm.navigate(target)
                            }
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val tint by animateColorAsState(
                    targetValue = if (selected) RevibeColors.TextPrimary else RevibeColors.TextSecondary,
                    animationSpec = tween(durationMillis = 160),
                    label = "bottom-nav-color",
                )
                BottomNavGlyph(
                    glyph = item.glyph,
                    selected = selected,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    label,
                    style = RevibeType.caption.copy(
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Normal,
                    ),
                    color = tint,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MiniPlayer(vm: AppViewModel, onOpen: () -> Unit) {
    val state by vm.playerState.collectAsState()
    val track = state.current ?: return
    val artworkUrl = vm.currentArtworkUrl.takeIf { vm.currentArtworkTrackId == track.id } ?: track.artworkUrl
    val fraction = if (state.durationMs > 0) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.horizontalGradient(listOf(RevibeColors.SurfaceRaised, RevibeColors.SurfaceHover)))
            .clickable(onClick = onOpen),
    ) {
        RevibeArtworkBackground(
            url = artworkUrl,
            loader = vm.artworkLoader,
            modifier = Modifier.matchParentSize(),
            placeholderSeed = track.title,
            scrimStart = Color.Black.copy(alpha = 0.62f),
            scrimMiddle = Color.Black.copy(alpha = 0.70f),
            scrimEnd = Color.Black.copy(alpha = 0.80f),
            blurRadius = 18.dp,
        )
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevibeArtworkFill(
                    artworkUrl,
                    vm.artworkLoader,
                    Modifier.size(42.dp),
                    cornerRadius = 4.dp,
                    placeholderSeed = track.title,
                    maxSizePx = 192,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = RevibeType.playerTitle,
                        color = RevibeColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track.artist,
                        style = RevibeType.playerArtist,
                        color = RevibeColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { vm.toggleLike(track) }, modifier = Modifier.size(38.dp)) {
                    Icon(
                        if (vm.isLiked(track.id)) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (vm.isLiked(track.id)) RevibeColors.Accent else RevibeColors.TextSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                IconButton(onClick = { vm.togglePlayPause() }, modifier = Modifier.size(42.dp)) {
                    Icon(
                        if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = RevibeColors.TextPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.12f))) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(2.dp)
                        .background(RevibeColors.Accent),
                )
            }
        }
    }
}

@Composable
private fun FullPlayer(
    vm: AppViewModel,
    onClose: () -> Unit,
    onQueue: () -> Unit,
    onLyrics: () -> Unit,
    sleepTimerMinutes: Int,
    onSleepTimer: (Int) -> Unit,
) {
    val state by vm.playerState.collectAsState()
    val track = state.current ?: return
    val artworkUrl = vm.currentArtworkUrl.takeIf { vm.currentArtworkTrackId == track.id } ?: track.artworkUrl
    val artworkColors = remember(vm.accent) { artworkMaterialColors(vm.accent) }
    var sleepTimerMenuOpen by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            // Swallows taps that miss a control; without this they reach the
            // navigation bar underneath and focus the screen behind the player.
            .overlayInputBlocker(),
    ) {
        RevibeArtworkBackground(
            artworkUrl,
            vm.artworkLoader,
            Modifier.matchParentSize(),
            placeholderSeed = track.title,
            scrimEnd = RevibeColors.Base.copy(alpha = 0.94f),
        )
        Column(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.10f),
                        0.55f to Color.Black.copy(alpha = 0.28f),
                        1f to RevibeColors.Base.copy(alpha = 0.94f),
                    ),
                )
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("PLAYING FROM", style = RevibeType.micro, color = RevibeColors.TextSecondary.copy(alpha = 0.8f))
                Text(
                    state.contextName.ifBlank { "ReVibe" },
                    style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                    color = RevibeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close player", tint = RevibeColors.TextPrimary, modifier = Modifier.size(28.dp))
            }
        }

        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val coverSize = minOf(maxWidth, maxHeight)
            RevibeArtworkFill(
                url = artworkUrl,
                loader = vm.artworkLoader,
                modifier = Modifier.size(coverSize),
                cornerRadius = 8.dp,
                placeholderSeed = track.title,
                maxSizePx = 1200,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).clickable {
                    onClose()
                    vm.openPlayingContext()
                },
            ) {
                Text(
                    track.title,
                    style = RevibeType.heading.copy(fontSize = 26.sp, lineHeight = 31.sp),
                    color = RevibeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    track.artist,
                    style = RevibeType.body.copy(fontSize = 16.sp),
                    color = RevibeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LikeCheck(liked = vm.isLiked(track.id)) { vm.toggleLike(track) }
        }
        Spacer(Modifier.height(12.dp))
        PlayerSeekBar(
            positionMs = state.positionMs,
            durationMs = state.durationMs,
            onSeek = vm::seekToFraction,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp)) {
            Text(formatDuration(state.positionMs), style = RevibeType.playerTime, color = RevibeColors.PlayerTime)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(state.durationMs), style = RevibeType.playerTime, color = RevibeColors.PlayerTime)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IconButton(onClick = { vm.toggleShuffle() }) {
                Icon(
                    Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.shuffle) RevibeColors.Accent else RevibeColors.TextSecondary,
                    modifier = Modifier.size(23.dp),
                )
            }
            IconButton(onClick = { vm.previousTrack() }) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = RevibeColors.TextPrimary, modifier = Modifier.size(34.dp))
            }
            Box(
                Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { vm.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = Color.Black,
                    modifier = Modifier.size(36.dp),
                )
            }
            IconButton(onClick = { vm.nextTrack() }) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = RevibeColors.TextPrimary, modifier = Modifier.size(34.dp))
            }
            Box {
                IconButton(onClick = { sleepTimerMenuOpen = true }) {
                    Icon(
                        Icons.Rounded.Timer,
                        contentDescription = "Sleep timer and repeat",
                        tint = if (sleepTimerMinutes > 0) RevibeColors.Accent else RevibeColors.TextSecondary,
                        modifier = Modifier.size(23.dp),
                    )
                }
                DropdownMenu(
                    expanded = sleepTimerMenuOpen,
                    onDismissRequest = { sleepTimerMenuOpen = false },
                    modifier = Modifier.background(RevibeColors.SurfaceRaised),
                ) {
                    DropdownMenuItem(
                        text = { Text("SLEEP TIMER", style = RevibeType.micro, color = RevibeColors.TextTertiary) },
                        enabled = false,
                        onClick = {},
                    )
                    listOf(0, 5, 15, 30, 45, 60).forEach { minutes ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (minutes == 0) "Off" else "$minutes minutes",
                                    style = RevibeType.label,
                                    color = if (sleepTimerMinutes == minutes) RevibeColors.Accent else RevibeColors.TextPrimary,
                                )
                            },
                            onClick = {
                                onSleepTimer(minutes)
                                sleepTimerMenuOpen = false
                                vm.showToast(if (minutes == 0) "Sleep timer off" else "Sleep timer: $minutes min")
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                when (state.repeat) {
                                    RepeatMode.OFF -> "Repeat: off"
                                    RepeatMode.ALL -> "Repeat: all"
                                    RepeatMode.ONE -> "Repeat: one"
                                },
                                style = RevibeType.label,
                                color = RevibeColors.TextPrimary,
                            )
                        },
                        onClick = {
                            vm.cycleRepeat()
                            sleepTimerMenuOpen = false
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        val lyricLines = vm.lyrics?.lines.orEmpty().filter { it.text.isNotBlank() }
        if (lyricLines.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(artworkColors.primaryContainer.copy(alpha = 0.92f))
                    .clickable(onClick = onLyrics)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text("Lyrics preview", style = RevibeType.caption, color = artworkColors.onPrimaryContainer.copy(alpha = 0.72f))
                Spacer(Modifier.height(6.dp))
                lyricLines.take(2).forEach { line ->
                    Text(
                        line.text,
                        style = RevibeType.title,
                        color = artworkColors.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Show lyrics",
                    style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                    color = artworkColors.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onLyrics) {
                Icon(Icons.Rounded.Lyrics, contentDescription = "Lyrics", tint = RevibeColors.TextPrimary, modifier = Modifier.size(24.dp))
            }
            IconButton(onClick = onQueue) {
                Icon(Icons.Rounded.QueueMusic, contentDescription = "Queue", tint = RevibeColors.TextPrimary, modifier = Modifier.size(24.dp))
            }
        }
        }
    }
}

/** Filled green check while the track is saved, matching the player reference. */
@Composable
private fun LikeCheck(liked: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (liked) Color(0xFF1ED760) else Color.Transparent)
            .then(if (liked) Modifier else Modifier.border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Check,
            contentDescription = if (liked) "Remove from Liked Songs" else "Add to Liked Songs",
            tint = if (liked) Color.Black else Color.White.copy(alpha = 0.75f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Thin seek bar with a small round thumb. Tapping anywhere seeks immediately;
 * dragging previews the position locally and seeks once on release so the
 * controller is not flooded with seeks while the thumb moves.
 */
@Composable
private fun PlayerSeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val fraction = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val shown = if (dragging) dragFraction else fraction

    Box(
        modifier
            .fillMaxWidth()
            .height(32.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    dragFraction = (down.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        if (!change.pressed) {
                            onSeek(dragFraction)
                            change.consume()
                            break
                        }
                        change.consume()
                    }
                    dragging = false
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val centerY = size.height / 2f
            val trackHeight = 3.dp.toPx()
            val thumbRadius = 6.dp.toPx()
            val radius = CornerRadius(trackHeight / 2f)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(size.width, trackHeight),
                cornerRadius = radius,
            )
            val playedWidth = size.width * shown
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(playedWidth, trackHeight),
                cornerRadius = radius,
            )
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(playedWidth.coerceIn(0f, size.width), centerY),
            )
        }
    }
}

@Composable
private fun QueueScreen(vm: AppViewModel, onClose: () -> Unit) {
    val state by vm.playerState.collectAsState()
    BackHandler { onClose() }
    Column(
        Modifier
            .fillMaxSize()
            .overlayInputBlocker()
            .background(RevibeColors.Base)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close queue", tint = RevibeColors.TextPrimary, modifier = Modifier.size(30.dp))
            }
            Text("Queue", style = RevibeType.heading, color = RevibeColors.TextPrimary, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.clearQueue() }) {
                Text("Clear", style = RevibeType.label, color = RevibeColors.TextSecondary)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Autoplay", style = RevibeType.title, color = RevibeColors.TextPrimary)
                Text(
                    "Keep playing similar music when the queue ends",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
            Switch(
                checked = state.autoplayEnabled,
                onCheckedChange = { vm.toggleAutoplay() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = RevibeColors.Base,
                    checkedTrackColor = RevibeColors.Accent,
                ),
            )
        }
        val currentEntry = state.entries.getOrNull(state.index)
        val upcoming = if (currentEntry == null) emptyList() else state.entries.drop(state.index + 1)
        if (currentEntry == null) {
            EmptyState("Your queue is empty", "Start a song, album or playlist to build a queue.")
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                item("queue-now-playing-header") {
                    Text(
                        "Now playing",
                        style = RevibeType.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                        color = RevibeColors.TextPrimary,
                        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp),
                    )
                }
                item("queue-now-playing") {
                    TrackRow(
                        track = currentEntry.track,
                        vm = vm,
                        playing = true,
                        onClick = { vm.playQueueAt(state.index) },
                    )
                }
                if (upcoming.isNotEmpty()) {
                    item("queue-next-header") {
                        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp)) {
                            Text(
                                "Next from: ${state.contextName.ifBlank { "Queue" }}",
                                style = RevibeType.title.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                                color = RevibeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            when (state.autoplayState) {
                                AutoplayState.REFILLING -> Text(
                                    "Finding more music…",
                                    style = RevibeType.caption.copy(fontSize = 11.sp),
                                    color = RevibeColors.TextTertiary,
                                )
                                AutoplayState.FAILED -> Text(
                                    state.autoplayMessage ?: "Recommendations are unavailable",
                                    style = RevibeType.caption.copy(fontSize = 11.sp),
                                    color = RevibeColors.Danger,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                else -> Unit
                            }
                        }
                    }
                    itemsIndexed(upcoming, key = { _, entry -> entry.entryId }) { offset, entry ->
                        val index = state.index + 1 + offset
                        TrackRow(
                            track = entry.track,
                            vm = vm,
                            onClick = { vm.playQueueAt(index) },
                            trailing = {
                                IconButton(onClick = { vm.removeQueueAt(index) }, modifier = Modifier.size(38.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove from queue", tint = RevibeColors.TextTertiary, modifier = Modifier.size(18.dp))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsScreen(vm: AppViewModel, onClose: () -> Unit) {
    val state by vm.playerState.collectAsState()
    BackHandler { onClose() }
    val lyrics: Lyrics? = vm.lyrics
    val track = state.current
    var menuOpen by remember { mutableStateOf(false) }
    // Spotify's lyrics view takes its flat backdrop from the current artwork.
    val backdrop = remember(vm.accent) { artworkMaterialColors(vm.accent).primaryContainer }

    Box(Modifier.fillMaxSize().background(backdrop).overlayInputBlocker()) {
        val lines = lyrics?.lines.orEmpty()
        val hasTiming = lyrics?.hasTimestamps == true
        if (lines.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                if (vm.lyricsLoading) {
                    Text(
                        "Finding lyrics…",
                        style = RevibeType.body,
                        color = Color.White.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No lyrics yet", style = RevibeType.heading, color = Color.White)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "ReVibe could not find timed lyrics for this track.",
                            style = RevibeType.body,
                            color = Color.White.copy(alpha = 0.65f),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "Retry",
                            style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f))
                                .clickable { vm.retryLyrics() }
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        } else {
            val position = state.positionMs + vm.lyricsOffsetMs
            val activeIndex = if (hasTiming) lines.indexOfLast { it.timeMs <= position }.coerceAtLeast(0) else -1
            val listState = rememberLazyListState()
            // Half-screen spacers let the first and last lines reach the centre.
            LyricsAutoScroll(
                listState = listState,
                listIndex = activeIndex + 1,
                enabled = hasTiming,
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Spacer(Modifier.fillParentMaxHeight(0.5f)) }
                itemsIndexed(lines) { index, line ->
                    val active = index == activeIndex
                    val emphasis by animateFloatAsState(
                        targetValue = if (active) 1f else 0f,
                        animationSpec = tween(durationMillis = 240),
                        label = "lyric-emphasis",
                    )
                    Text(
                        line.text,
                        style = RevibeType.heading.copy(
                            fontSize = (20f + 4f * emphasis).sp,
                            lineHeight = (28f + 5f * emphasis).sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = lerp(Color.White.copy(alpha = 0.62f), Color.White, emphasis),
                    )
                }
                item { Spacer(Modifier.fillParentMaxHeight(0.5f)) }
            }
            // Fade the scrolling lines out under the fixed header and controls.
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(190.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to backdrop,
                            0.5f to backdrop,
                            1f to backdrop.copy(alpha = 0f),
                        ),
                    ),
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(400.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to backdrop.copy(alpha = 0f),
                            0.4f to backdrop.copy(alpha = 0.7f),
                            0.72f to backdrop.copy(alpha = 0.96f),
                            1f to backdrop,
                        ),
                    ),
            )
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Close lyrics",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        track?.title ?: "Lyrics",
                        style = RevibeType.bodyStrong.copy(fontSize = 15.sp),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track?.artist.orEmpty(),
                        style = RevibeType.caption.copy(fontSize = 12.sp),
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "Lyrics options",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        modifier = Modifier.width(220.dp),
                        offset = DpOffset(0.dp, 6.dp),
                        shape = RoundedCornerShape(16.dp),
                        containerColor = RevibeColors.SurfaceRaised,
                        tonalElevation = 0.dp,
                        shadowElevation = 14.dp,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    ) {
                        LyricsMenuItem("Lyrics −0.4s", Icons.Rounded.Remove) {
                            menuOpen = false
                            vm.shiftLyricsOffset(-400)
                        }
                        LyricsMenuItem("Lyrics +0.4s", Icons.Rounded.Add) {
                            menuOpen = false
                            vm.shiftLyricsOffset(400)
                        }
                        Box(
                            Modifier
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(Color.White.copy(alpha = 0.08f)),
                        )
                        LyricsMenuItem("Reload lyrics", Icons.Rounded.Refresh) {
                            menuOpen = false
                            vm.retryLyrics()
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // Bottom player: progress, times, then play/pause.
            Spacer(Modifier.height(10.dp))
            PlayerSeekBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                onSeek = vm::seekToFraction,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp)) {
                Text(formatDuration(state.positionMs), style = RevibeType.playerTime, color = Color.White.copy(alpha = 0.6f))
                Spacer(Modifier.weight(1f))
                Text(formatDuration(state.durationMs), style = RevibeType.playerTime, color = Color.White.copy(alpha = 0.6f))
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { vm.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = Color.Black,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun LyricsMenuItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = RevibeColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    label,
                    style = RevibeType.label.copy(fontSize = 14.sp),
                    color = RevibeColors.TextPrimary,
                )
            }
        },
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.heightIn(min = 46.dp),
    )
}

@Composable
private fun AddToPlaylistDialog(vm: AppViewModel, track: Track, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = RevibeColors.SurfaceRaised,
        title = { Text("Add to playlist", color = RevibeColors.TextPrimary) },
        text = {
            Column {
                Text(
                    "${track.title} · ${track.artist}",
                    style = RevibeType.caption,
                    color = RevibeColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                if (vm.playlists.isEmpty()) {
                    Text(
                        "No playlists yet. Create one from Your Library, then add this song.",
                        style = RevibeType.body,
                        color = RevibeColors.TextTertiary,
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(vm.playlists, key = { it.id }) { playlist ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { vm.addToPlaylist(playlist.id, track) }
                                    .padding(horizontal = 4.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlaylistArtwork(
                                    playlist = playlist,
                                    vm = vm,
                                    modifier = Modifier.size(44.dp),
                                    cornerRadius = 4.dp,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        playlist.name,
                                        style = RevibeType.body.copy(fontWeight = FontWeight.Medium),
                                        color = RevibeColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${playlist.trackCount} ${if (playlist.trackCount == 1) "song" else "songs"}",
                                        style = RevibeType.caption,
                                        color = RevibeColors.TextTertiary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text("Done", color = RevibeColors.TextSecondary) }
        },
    )
}

@Composable
private fun CreatePlaylistOptionsDialog(
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RevibeColors.SurfaceRaised,
        title = { Text("New playlist", color = RevibeColors.TextPrimary) },
        text = {
            Text(
                "Start with an empty playlist and add tracks yourself.",
                style = RevibeType.caption,
                color = RevibeColors.TextSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onCreate) { Text("Create playlist", color = RevibeColors.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = RevibeColors.TextSecondary) }
        },
    )
}

@Composable
private fun MandatoryUpdateScreen(vm: AppViewModel, update: UpdateState) {
    val available = update.available
    val notes = available?.releaseNotes.orEmpty()
    val busy = update.isBusy
    BackHandler(enabled = true) { }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RevibeColors.Base)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(20.dp))
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(RevibeColors.Accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Refresh,
                contentDescription = null,
                tint = RevibeColors.Accent,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text("Update required", style = RevibeType.heading, color = RevibeColors.TextPrimary)
        Spacer(Modifier.height(10.dp))
        Text(
            when {
                available != null ->
                    "ReVibe ${available.version} must be installed before you can keep using the app."
                update.requiredVersion != null ->
                    "ReVibe ${update.requiredVersion} must be installed before you can keep using the app."
                else -> "A newer version of ReVibe is required before you can keep using the app."
            },
            style = RevibeType.body,
            color = RevibeColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        val requiredLabel = update.requiredVersion ?: update.requiredMinimumVersionCode?.let { "versionCode $it" }
        Text(
            "Installed ${update.currentVersion}" +
                if (requiredLabel != null) "  ·  required $requiredLabel" else "",
            style = RevibeType.caption,
            color = RevibeColors.TextTertiary,
        )

        if (notes.isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(RevibeColors.Surface)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                Text("What's new", style = RevibeType.label, color = RevibeColors.TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(
                    notes.take(4_000),
                    style = RevibeType.caption,
                    color = RevibeColors.TextSecondary,
                )
            }
        } else {
            Spacer(Modifier.weight(1f))
        }

        val progress = update.progress
        if (progress != null && update.phase == UpdatePhase.DOWNLOADING) {
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(RevibeColors.SurfaceRaised),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(6.dp)
                        .background(RevibeColors.Accent),
                )
            }
        }

        val message = update.message
        if (message != null && update.phase in setOf(UpdatePhase.ERROR, UpdatePhase.INSTALLING)) {
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                style = RevibeType.caption,
                color = if (update.phase == UpdatePhase.ERROR) RevibeColors.Danger else RevibeColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { if (available != null) vm.installUpdate() else vm.checkForUpdates() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = RevibeColors.Accent,
                contentColor = RevibeColors.OnAccent,
            ),
        ) {
            Text(
                when (update.phase) {
                    UpdatePhase.CHECKING -> "Checking for updates…"
                    UpdatePhase.DOWNLOADING -> "Downloading…"
                    UpdatePhase.VERIFYING -> "Verifying download…"
                    UpdatePhase.INSTALLING -> "Installing…"
                    else -> if (available != null) "Update now" else "Check for updates"
                },
            )
        }
        if (update.phase == UpdatePhase.ERROR) {
            TextButton(onClick = { vm.checkForUpdates() }) {
                Text("Check again", color = RevibeColors.TextSecondary)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "The Android installer opens to finish the update. ReVibe stays locked until it is installed.",
            style = RevibeType.micro,
            color = RevibeColors.TextTertiary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun UpdateAvailableDialog(
    version: String,
    notes: String,
    mandatory: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
    onLater: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!mandatory) onLater() },
        containerColor = RevibeColors.SurfaceRaised,
        title = { Text(if (mandatory) "Required update" else "Update available", color = RevibeColors.TextPrimary) },
        text = {
            Column {
                Text(
                    "ReVibe $version is ready to install.",
                    style = RevibeType.body,
                    color = RevibeColors.TextPrimary,
                )
                if (notes.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        notes.take(700),
                        style = RevibeType.caption,
                        color = RevibeColors.TextSecondary,
                        maxLines = 10,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onInstall,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RevibeColors.Accent,
                    contentColor = RevibeColors.OnAccent,
                ),
            ) {
                Text(if (busy) "Preparing…" else "Download and install")
            }
        },
        dismissButton = if (mandatory) null else {
            { TextButton(onClick = onLater) { Text("Later", color = RevibeColors.TextSecondary) } }
        },
    )
}

@Composable
private fun CreatePlaylistDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RevibeColors.SurfaceRaised,
        title = { Text("New playlist", color = RevibeColors.TextPrimary) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("My playlist", color = RevibeColors.TextTertiary) },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.ifBlank { "My playlist" }) },
                colors = ButtonDefaults.buttonColors(containerColor = RevibeColors.Accent, contentColor = RevibeColors.OnAccent),
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = RevibeColors.TextSecondary) }
        },
    )
}

/**
 * Consumes taps that miss an actual control. Full-screen player layers sit in a
 * Box above the Scaffold, so without this a miss reaches the navigation bar
 * underneath and silently changes the screen behind the player.
 */
@Composable
private fun Modifier.overlayInputBlocker(): Modifier = clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClick = {},
)
