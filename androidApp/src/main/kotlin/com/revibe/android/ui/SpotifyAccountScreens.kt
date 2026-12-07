package com.revibe.android.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.android.spotify.SpotifyLoginActivity
import com.revibe.imports.SpotifyPlaylistPreview
import com.revibe.imports.MatchStatus
import com.revibe.spotify.SpotifyPlaylistSource
import com.revibe.ui.AppViewModel
import com.revibe.ui.screens.ImportProgressBar
import com.revibe.ui.screens.ImportProgressLine
import com.revibe.ui.screens.ImportStatTile
import com.revibe.ui.screens.SpotifyImportEntry
import com.revibe.ui.components.SpotifyLogo
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import kotlinx.coroutines.delay

/**
 * Android direct Spotify import. Sign-in uses a WebView so Spotify's own login
 * page can set the `sp_dc` session cookie; the cookie never leaves the device
 * except to Spotify's own endpoints.
 */
@Composable
fun SpotifyAccountScreen(vm: AppViewModel) {
    val authenticated by vm.spotifyAuthState.collectAsState()
    val context = LocalContext.current
    val spotifyLogin =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                SpotifyLoginActivity.sessionFrom(result.data)?.let(vm::signInSpotify)
            }
        }
    val previews = vm.spotifyPreviews
    val preview = previews.getOrNull(vm.spotifyPreviewIndex)
    val summary = vm.spotifyDirectSummary
    val accountPlaylists = vm.spotifyAccountPlaylists
    val linkFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // "Import playlist" lands with the link field focused and the keyboard ready.
    LaunchedEffect(Unit) {
        if (!vm.spotifyLinkEntry) return@LaunchedEffect
        repeat(20) {
            if (runCatching { linkFocus.requestFocus() }.isSuccess) {
                keyboard?.show()
                return@LaunchedEffect
            }
            delay(16)
        }
    }

    val canGoBack = summary != null || preview != null || accountPlaylists != null
    val goBackInFlow = {
        when {
            summary != null -> vm.leaveImportScreens()
            preview != null -> vm.backFromSpotifyReview()
            accountPlaylists != null -> vm.clearSpotifyAccountImport()
            else -> Unit
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = if (canGoBack) 4.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canGoBack) {
                IconButton(onClick = goBackInFlow) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = RevibeColors.TextPrimary)
                }
            }
            SpotifyLogo(size = 28.dp)
            Spacer(Modifier.size(10.dp))
            Text(
                "Spotify",
                style = RevibeType.display.copy(fontSize = 28.sp),
                color = RevibeColors.TextPrimary,
            )
        }
        LazyColumn(
            Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                summary != null -> item {
                    var showAllUnmatched by remember { mutableStateOf(false) }
                    val alreadyInLibrary = summary.tracksAdded == 0 && summary.alreadyImported > 0
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(RevibeColors.Surface)
                            .border(1.dp, RevibeColors.OutlineSoft, RoundedCornerShape(18.dp))
                            .padding(16.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(RevibeColors.Accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.CheckCircle, null, tint = RevibeColors.Accent, modifier = Modifier.size(24.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "IMPORT COMPLETE",
                                    style = RevibeType.caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp),
                                    color = RevibeColors.Accent,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    summary.playlistName ?: "Imported playlist",
                                    style = RevibeType.title,
                                    color = RevibeColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (alreadyInLibrary) {
                                        "Already in your music library · Spotify"
                                    } else {
                                        "Ready in your music library · Spotify"
                                    },
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImportStatTile("Tracks added", summary.tracksAdded, RevibeColors.Accent, Modifier.weight(1f))
                            ImportStatTile("Needs review", summary.needsReview, Color(0xFFFFC857), Modifier.weight(1f))
                            ImportStatTile("Unmatched", summary.unmatched.size, RevibeColors.TextSecondary, Modifier.weight(1f))
                        }
                        if (summary.notes.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(RevibeColors.SurfaceRaised)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                summary.notes.forEach { note ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("•", style = RevibeType.caption, color = RevibeColors.Accent)
                                        Text(note, style = RevibeType.caption, color = RevibeColors.TextSecondary)
                                    }
                                }
                            }
                        }
                        if (summary.unmatched.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(RevibeColors.SurfaceRaised)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "Not found in the catalog",
                                        style = RevibeType.label,
                                        color = RevibeColors.TextSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text("${summary.unmatched.size}", style = RevibeType.caption, color = RevibeColors.TextTertiary)
                                }
                                Spacer(Modifier.height(6.dp))
                                val visible = if (showAllUnmatched) summary.unmatched else summary.unmatched.take(5)
                                visible.forEach { track ->
                                    Text(
                                        "• ${track.displayName}",
                                        style = RevibeType.caption,
                                        color = RevibeColors.TextTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    )
                                }
                                if (summary.unmatched.size > 5) {
                                    Text(
                                        if (showAllUnmatched) "Show less" else "Show all ${summary.unmatched.size}",
                                        style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                                        color = RevibeColors.Accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { showAllUnmatched = !showAllUnmatched }
                                            .padding(horizontal = 4.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        summary.primaryPlaylistId?.let { id ->
                            Button(
                                onClick = { vm.openPlaylist(id) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = RevibeColors.Accent,
                                    contentColor = RevibeColors.OnAccent,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("Open playlist")
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ReviewTextAction("Import another", { vm.beginSpotifyAccountImport() })
                            ReviewTextAction("Done", vm::leaveImportScreens)
                        }
                    }
                }

                preview != null -> {
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(RevibeColors.Surface)
                                .padding(16.dp),
                        ) {
                            Text(
                                "REVIEW SPOTIFY IMPORT",
                                style = RevibeType.caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                                color = RevibeColors.TextTertiary,
                            )
                            Spacer(Modifier.height(10.dp))
                            if (previews.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(previews) { index, item ->
                                        Chip(
                                            item.name,
                                            index == vm.spotifyPreviewIndex,
                                            onClick = { vm.selectSpotifyPreview(index) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RevibeArtworkFill(
                                    url = preview.coverUrl,
                                    loader = vm.artworkLoader,
                                    modifier = Modifier.size(56.dp),
                                    cornerRadius = 8.dp,
                                    placeholderSeed = preview.sourceId,
                                    maxSizePx = 256,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        preview.name,
                                        style = RevibeType.title,
                                        color = RevibeColors.TextPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Spotify · ${preview.tracks.size} source tracks",
                                        style = RevibeType.caption,
                                        color = RevibeColors.TextTertiary,
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ReviewStatTile("Matched", preview.matchedCount - preview.tracks.count { it.status == MatchStatus.NEEDS_REVIEW }, RevibeColors.Accent, Modifier.weight(1f))
                                ReviewStatTile(
                                    "Needs review",
                                    preview.tracks.count { it.status == MatchStatus.NEEDS_REVIEW },
                                    Color(0xFFFFC857),
                                    Modifier.weight(1f),
                                )
                                ReviewStatTile("Unmatched", preview.unmatchedCount, RevibeColors.TextSecondary, Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${preview.selectedCount}/${preview.tracks.size}",
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                    modifier = Modifier.weight(1f),
                                )
                                ReviewPill("Select all", Icons.Rounded.Check, enabled = !vm.spotifyDirectBusy) {
                                    vm.setAllSpotifyPreviewTracks(true)
                                }
                                Spacer(Modifier.size(6.dp))
                                ReviewPill("Matched only", Icons.Rounded.FilterAlt, enabled = !vm.spotifyDirectBusy) {
                                    vm.selectOnlyMatchedSpotifyTracks()
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Box(Modifier.fillMaxWidth().height(1.dp).background(RevibeColors.OutlineSoft))
                            Spacer(Modifier.height(12.dp))
                            Text("Add to", style = RevibeType.label, color = RevibeColors.TextSecondary)
                            Spacer(Modifier.height(8.dp))
                            if (previews.size == 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item {
                                        Chip(
                                            "New playlist",
                                            vm.spotifyPreviewDestination == null,
                                            onClick = { vm.spotifyPreviewDestination = null },
                                        )
                                    }
                                    items(vm.playlists, key = { it.id }) { playlist ->
                                        Chip(
                                            playlist.name,
                                            vm.spotifyPreviewDestination == playlist.id,
                                            onClick = { vm.spotifyPreviewDestination = playlist.id },
                                        )
                                    }
                                }
                                if (vm.spotifyPreviewDestination == null) {
                                    OutlinedTextField(
                                        value = vm.spotifyPreviewName,
                                        onValueChange = { vm.spotifyPreviewName = it },
                                        label = { Text("Playlist name") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                    )
                                }
                            } else {
                                Text(
                                    "Each selected Spotify playlist becomes its own ReVibe playlist.",
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                )
                            }
                        }
                    }
                    itemsIndexed(preview.tracks, key = { index, item -> "${preview.sourceId}-$index-${item.source.title}" }) { index, item ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = item.track != null && !vm.spotifyDirectBusy) {
                                    vm.toggleSpotifyPreviewTrack(index)
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(if (item.selected) RevibeColors.Accent else Color.Transparent)
                                    .border(1.dp, if (item.selected) RevibeColors.Accent else RevibeColors.Outline, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (item.selected) Text("✓", color = RevibeColors.OnAccent, style = RevibeType.caption)
                            }
                            Spacer(Modifier.size(12.dp))
                            RevibeArtworkFill(
                                url = item.track?.artworkUrl,
                                loader = vm.artworkLoader,
                                modifier = Modifier.size(40.dp),
                                cornerRadius = 6.dp,
                                placeholderSeed = item.source.title,
                                maxSizePx = 160,
                            )
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.track?.title ?: item.source.title,
                                    style = RevibeType.bodyStrong,
                                    color = RevibeColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    item.track?.artist?.takeIf { it.isNotBlank() } ?: item.source.artist,
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                    maxLines = 1,
                                )
                            }
                            val statusColor = when (item.status) {
                                MatchStatus.MATCHED -> RevibeColors.Accent
                                MatchStatus.NEEDS_REVIEW -> Color(0xFFFFC857)
                                else -> RevibeColors.TextTertiary
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    item.status.label,
                                    style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                                    color = statusColor,
                                )
                                if (item.confidence > 0f) {
                                    Text(
                                        "${(item.confidence * 100).toInt()}% match",
                                        style = RevibeType.caption.copy(fontSize = 10.sp),
                                        color = RevibeColors.TextTertiary,
                                    )
                                }
                            }
                        }
                    }
                }

                accountPlaylists != null && authenticated -> {
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(RevibeColors.Surface)
                                .padding(16.dp),
                        ) {
                            Text(
                                "YOUR SPOTIFY LIBRARY",
                                style = RevibeType.caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                                color = RevibeColors.TextTertiary,
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "${vm.spotifySelectedUris.size} of ${accountPlaylists.size} selected",
                                style = RevibeType.title,
                                color = RevibeColors.TextPrimary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Playlists load from your Spotify library, including folders and Liked Songs.",
                                style = RevibeType.caption,
                                color = RevibeColors.TextTertiary,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ReviewTextAction("Select all", vm::selectAllSpotifyPlaylists, enabled = !vm.spotifyDirectBusy)
                                ReviewTextAction("Import by public link", vm::showSpotifyPublicLinkImport, enabled = !vm.spotifyDirectBusy)
                            }
                        }
                    }
                    items(accountPlaylists, key = { it.uri }) { playlist ->
                        val selected = playlist.uri in vm.spotifySelectedUris
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) RevibeColors.SurfaceRaised else Color.Transparent)
                                .clickable { vm.toggleSpotifyPlaylist(playlist.uri) }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) RevibeColors.Accent else Color.Transparent)
                                    .border(1.dp, if (selected) RevibeColors.Accent else RevibeColors.Outline, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) Text("✓", style = RevibeType.caption.copy(fontSize = 12.sp), color = RevibeColors.OnAccent)
                            }
                            RevibeArtworkFill(
                                url = playlist.image,
                                loader = vm.artworkLoader,
                                modifier = Modifier.size(40.dp),
                                cornerRadius = 6.dp,
                                placeholderSeed = playlist.uri,
                                maxSizePx = 160,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    playlist.name,
                                    style = RevibeType.bodyStrong,
                                    color = RevibeColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val details =
                                    listOfNotNull(
                                        playlist.owner?.takeIf(String::isNotBlank),
                                        playlist.folderPath.takeIf(List<String>::isNotEmpty)?.joinToString(" / "),
                                        if (playlist.source == SpotifyPlaylistSource.LIKED_SONGS) "Liked Songs" else null,
                                        playlist.trackCount.takeIf { it > 0 }?.let { "$it tracks" },
                                    ).joinToString(" · ")
                                if (details.isNotBlank()) {
                                    Text(details, style = RevibeType.caption, color = RevibeColors.TextTertiary, maxLines = 1)
                                }
                            }
                        }
                    }
                }

                else -> {
                    item {
                        SpotifyImportEntry(
                            vm = vm,
                            signedIn = authenticated,
                            onSignIn = {
                                spotifyLogin.launch(
                                    Intent(context, SpotifyLoginActivity::class.java),
                                )
                            },
                            focusRequester = if (vm.spotifyLinkEntry) linkFocus else null,
                        )
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
            item {
                Spacer(Modifier.height(30.dp))
            }
        }
        if (preview != null && summary == null) {
            ReviewImportFooter(vm, preview)
        } else if (accountPlaylists != null && authenticated && summary == null) {
            ChooserFooter(vm, accountPlaylists.size)
        }
    }
}
@Composable
private fun ReviewImportFooter(vm: AppViewModel, preview: SpotifyPlaylistPreview) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RevibeColors.Surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(RevibeColors.OutlineSoft))
        Spacer(Modifier.height(10.dp))
        if (vm.spotifyDirectBusy) {
            ImportProgressLine(
                vm.spotifyDirectProgress.stage,
                vm.spotifyDirectProgress.current,
                vm.spotifyDirectProgress.total,
            )
            ImportProgressBar(vm.spotifyDirectProgress.current, vm.spotifyDirectProgress.total)
            Spacer(Modifier.height(8.dp))
        }
        vm.spotifyDirectError?.let {
            Text(it, style = RevibeType.caption, color = RevibeColors.Danger)
        }
        vm.spotifyDirectFailures.forEach {
            Text(it, style = RevibeType.caption, color = RevibeColors.Danger)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${preview.selectedCount} of ${preview.tracks.size} tracks selected",
                    style = RevibeType.bodyStrong.copy(fontSize = 15.sp),
                    color = RevibeColors.TextPrimary,
                )
            }
            Spacer(Modifier.size(10.dp))
            Button(
                onClick = { vm.confirmSpotifyAccountImport() },
                enabled = !vm.spotifyDirectBusy && preview.selectedCount > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RevibeColors.Accent,
                    contentColor = RevibeColors.OnAccent,
                ),
            ) { Text("Import ${preview.selectedCount}") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            ReviewTextAction("Back to playlists", vm::backFromSpotifyReview, enabled = !vm.spotifyDirectBusy)
            Spacer(Modifier.size(8.dp))
            OutlinedButton(
                onClick = { vm.leaveImportScreens() },
                enabled = !vm.spotifyDirectBusy,
                shape = CircleShape,
                border = BorderStroke(1.dp, RevibeColors.Outline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RevibeColors.TextPrimary),
            ) { Text("Cancel") }
        }
    }
}

@Composable
private fun ChooserFooter(vm: AppViewModel, total: Int) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RevibeColors.Surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(RevibeColors.OutlineSoft))
        Spacer(Modifier.height(10.dp))
        if (vm.spotifyDirectBusy) {
            ImportProgressLine(
                vm.spotifyDirectProgress.stage,
                vm.spotifyDirectProgress.current,
                vm.spotifyDirectProgress.total,
            )
            ImportProgressBar(vm.spotifyDirectProgress.current, vm.spotifyDirectProgress.total)
            Spacer(Modifier.height(8.dp))
        }
        vm.spotifyDirectError?.let {
            Text(it, style = RevibeType.caption, color = RevibeColors.Danger)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${vm.spotifySelectedUris.size} of $total playlists selected",
                    style = RevibeType.bodyStrong.copy(fontSize = 15.sp),
                    color = RevibeColors.TextPrimary,
                )
                Text(
                    "Matches are checked before anything is saved.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
            }
            Spacer(Modifier.size(10.dp))
            Button(
                onClick = { vm.reviewSpotifyPlaylists() },
                enabled = !vm.spotifyDirectBusy && vm.spotifySelectedUris.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RevibeColors.Accent,
                    contentColor = RevibeColors.OnAccent,
                ),
            ) { Text("Review ${vm.spotifySelectedUris.size}") }
        }
    }
}

@Composable
private fun ReviewPill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(RevibeColors.SurfaceRaised)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = RevibeColors.TextSecondary, modifier = Modifier.size(14.dp))
        Text(text, style = RevibeType.caption.copy(fontWeight = FontWeight.Bold), color = RevibeColors.TextPrimary)
    }
}

@Composable
private fun ReviewStatTile(label: String, value: Int, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text("$value", style = RevibeType.title, color = accent)
        Spacer(Modifier.height(2.dp))
        Text(label, style = RevibeType.caption, color = RevibeColors.TextSecondary, maxLines = 2)
    }
}

@Composable
private fun ReviewTextAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Text(
        text = text,
        style = RevibeType.label.copy(fontWeight = FontWeight.Bold),
        color = if (enabled) RevibeColors.TextSecondary else RevibeColors.TextTertiary.copy(alpha = 0.5f),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}
