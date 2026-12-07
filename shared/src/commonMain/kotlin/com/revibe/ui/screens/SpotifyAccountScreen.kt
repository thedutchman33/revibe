package com.revibe.ui.screens

import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.imports.SpotifyPlaylistPreview
import com.revibe.imports.MatchStatus
import com.revibe.ui.AppViewModel
import com.revibe.ui.components.Artwork
import com.revibe.ui.components.ButtonKind
import com.revibe.ui.components.Chip
import com.revibe.ui.components.RevibeButton
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType
import kotlinx.coroutines.delay

/**
 * Direct Spotify import: either a public playlist/album link (no account) or a
 * signed-in web-player library. The account path uses the same `sp_dc` session
 * cookie the Spotify web player issues; no OAuth client or Spotify Web API app
 * is involved.
 */
@Composable
fun SpotifyAccountScreen(vm: AppViewModel) {
    val authenticated by vm.spotifyAuthState.collectAsState()
    val previews = vm.spotifyPreviews
    val preview = previews.getOrNull(vm.spotifyPreviewIndex)
    val summary = vm.spotifyDirectSummary
    val accountPlaylists = vm.spotifyAccountPlaylists
    val linkFocus = remember { FocusRequester() }

    // "Import playlist" lands with the link field already focused, ready to paste.
    LaunchedEffect(Unit) {
        if (!vm.spotifyLinkEntry) return@LaunchedEffect
        repeat(20) {
            if (runCatching { linkFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(16)
        }
    }

    // The summary must win over any preview left from the import that just
    // finished, otherwise the review card hides the completion card.
    if (preview != null && summary == null) {
        SpotifyReviewPane(vm, preview, previews)
        return
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(start = 24.dp, end = 16.dp, top = 10.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ImportHeader(
                title = "Import from Spotify",
                onBack = when {
                    summary != null -> vm::leaveImportScreens
                    accountPlaylists != null -> vm::clearSpotifyAccountImport
                    else -> vm::leaveImportScreens
                },
            )
        }
        when {
            summary != null -> item {
                PlaylistImportSummaryCard(
                    summary = summary,
                    onOpenPlaylist = summary.primaryPlaylistId?.let { id -> { vm.openPlaylist(id) } },
                    onImportAnother = { vm.beginSpotifyAccountImport() },
                    onDone = vm::leaveImportScreens,
                )
            }

            accountPlaylists != null && authenticated -> {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(RevibeColors.Surface)
                            .padding(20.dp),
                    ) {
                        Text(
                            "YOUR SPOTIFY LIBRARY",
                            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                            color = RevibeColors.TextTertiary,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "${vm.spotifySelectedUris.size} of ${accountPlaylists.size} selected",
                            style = RevibeType.heading.copy(fontSize = 22.sp),
                            color = RevibeColors.TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Playlists load from your Spotify library, including folders and Liked Songs. Nothing is written until you review the matches.",
                            style = RevibeType.caption,
                            color = RevibeColors.TextTertiary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextAction("Select all", vm::selectAllSpotifyPlaylists, enabled = !vm.spotifyDirectBusy)
                            TextAction("Import by public link", vm::showSpotifyPublicLinkImport, enabled = !vm.spotifyDirectBusy)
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
                            .padding(horizontal = 10.dp, vertical = 9.dp),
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
                        Artwork(
                            playlist.image,
                            Modifier.size(40.dp),
                            cornerRadius = 6.dp,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                playlist.name,
                                style = RevibeType.bodyStrong,
                                color = RevibeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val details = buildList {
                                playlist.owner?.takeIf(String::isNotBlank)?.let(::add)
                                playlist.folderPath.takeIf(List<String>::isNotEmpty)?.let { add(it.joinToString(" / ")) }
                                if (playlist.source.name == "LIKED_SONGS") add("Liked Songs")
                                if (playlist.trackCount > 0) add("${playlist.trackCount} tracks")
                            }.joinToString(" · ")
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
                        onSignIn = vm::signInSpotifyWithBrowser,
                        signInNote = if (!vm.spotifyBrowserLoginAvailable) {
                            "Browser sign-in is unavailable. Rebuild the desktop app so revibe-wv2-helper.exe is packaged."
                        } else {
                            null
                        },
                        focusRequester = if (vm.spotifyLinkEntry) linkFocus else null,
                    )
                }
            }
        }
        }
        if (accountPlaylists != null && authenticated) {
            SpotifyChooserFooter(vm, accountPlaylists.size)
        }
    }
}
@Composable
private fun SpotifyReviewPane(
    vm: AppViewModel,
    preview: SpotifyPlaylistPreview,
    previews: List<SpotifyPlaylistPreview>,
) {
    var expanded by remember { mutableStateOf(true) }
    val needsReview = preview.tracks.count { it.status == MatchStatus.NEEDS_REVIEW }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 16.dp, top = 10.dp),
    ) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ImportHeader(
                    title = "Import from Spotify",
                    onBack = vm::backFromSpotifyReview,
                )
            }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(RevibeColors.Surface)
                        .padding(20.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "REVIEW SPOTIFY IMPORT",
                            style = RevibeType.caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
                            color = RevibeColors.TextTertiary,
                            modifier = Modifier.weight(1f),
                        )
                        TextAction(if (expanded) "Hide details" else "Show details", { expanded = !expanded })
                    }
                    if (expanded) {
                        Spacer(Modifier.height(12.dp))
                        if (previews.size > 1) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(previews, key = { _, item -> item.sourceId }) { index, item ->
                                    Chip(
                                        item.name,
                                        index == vm.spotifyPreviewIndex,
                                        onClick = { vm.selectSpotifyPreview(index) },
                                        horizontalPadding = 12.dp,
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Artwork(
                                preview.coverUrl,
                                Modifier.size(56.dp),
                                cornerRadius = 8.dp,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    preview.name,
                                    style = RevibeType.heading.copy(fontSize = 24.sp),
                                    color = RevibeColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Spotify · ${preview.tracks.size} source tracks" +
                                        if (preview.reachedTrackLimit) " · stopped at the 100k limit" else "",
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ReviewStatTile("Matched", preview.matchedCount - needsReview, RevibeColors.Accent, Modifier.weight(1f))
                            ReviewStatTile("Needs review", needsReview, Color(0xFFFFC857), Modifier.weight(1f))
                            ReviewStatTile("Unmatched", preview.unmatchedCount, RevibeColors.TextSecondary, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${preview.selectedCount} of ${preview.tracks.size} selected",
                                style = RevibeType.caption,
                                color = RevibeColors.TextTertiary,
                                modifier = Modifier.weight(1f),
                            )
                            ReviewPill("Select all", Icons.Rounded.Check, enabled = !vm.spotifyDirectBusy) {
                                vm.setAllSpotifyPreviewTracks(true)
                            }
                            Spacer(Modifier.width(6.dp))
                            ReviewPill("Matched only", Icons.Rounded.FilterAlt, enabled = !vm.spotifyDirectBusy) {
                                vm.selectOnlyMatchedSpotifyTracks()
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(RevibeColors.OutlineSoft))
                        Spacer(Modifier.height(14.dp))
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
                                        horizontalPadding = 12.dp,
                                    )
                                }
                            }
                            if (vm.spotifyPreviewDestination == null) {
                                Spacer(Modifier.height(12.dp))
                                ImportNameField(
                                    vm.spotifyPreviewName,
                                    { vm.spotifyPreviewName = it },
                                    placeholder = preview.name,
                                    enabled = !vm.spotifyDirectBusy,
                                )
                            }
                        } else {
                            Text(
                                "Each selected Spotify playlist becomes its own ReVibe playlist.",
                                style = RevibeType.caption,
                                color = RevibeColors.TextTertiary,
                            )
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    preview.name,
                                    style = RevibeType.bodyStrong.copy(fontSize = 16.sp),
                                    color = RevibeColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "${preview.matchedCount - needsReview} matched · $needsReview to review · " +
                                        "${preview.unmatchedCount} unmatched",
                                    style = RevibeType.caption,
                                    color = RevibeColors.TextTertiary,
                                )
                            }
                            Text(
                                "${preview.selectedCount} of ${preview.tracks.size}",
                                style = RevibeType.caption.copy(fontWeight = FontWeight.Bold),
                                color = RevibeColors.TextSecondary,
                            )
                        }
                    }
                }
            }
            itemsIndexed(preview.tracks, key = { index, item -> "${preview.sourceId}-$index-${item.source.title}" }) { index, item ->
                PreviewTrackRow(
                    index = index,
                    title = item.track?.title ?: item.source.title,
                    subtitle = listOf(item.source.artist, item.source.album).filter { it.isNotBlank() }.joinToString(" · "),
                    artwork = item.track?.artworkUrl,
                    status = item.status,
                    confidence = item.confidence,
                    selected = item.selected,
                    enabled = item.track != null && !vm.spotifyDirectBusy,
                    onClick = { vm.toggleSpotifyPreviewTrack(index) },
                )
            }
            item {
                Spacer(Modifier.height(4.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(RevibeColors.Surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (vm.spotifyDirectBusy) {
                ImportProgressLine(
                    vm.spotifyDirectProgress.stage,
                    vm.spotifyDirectProgress.current,
                    vm.spotifyDirectProgress.total,
                )
                ImportProgressBar(vm.spotifyDirectProgress.current, vm.spotifyDirectProgress.total)
                Spacer(Modifier.height(8.dp))
            }
            vm.spotifyDirectError?.let { ImportError(it) }
            vm.spotifyDirectFailures.forEach { ImportError(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${preview.selectedCount} of ${preview.tracks.size} tracks selected",
                        style = RevibeType.bodyStrong.copy(fontSize = 15.sp),
                        color = RevibeColors.TextPrimary,
                    )
                }
                TextAction("Back to playlists", vm::backFromSpotifyReview, enabled = !vm.spotifyDirectBusy)
                Spacer(Modifier.width(4.dp))
                RevibeButton(
                    text = "Cancel",
                    onClick = vm::leaveImportScreens,
                    kind = ButtonKind.Outline,
                    enabled = !vm.spotifyDirectBusy,
                )
                Spacer(Modifier.width(10.dp))
                Box(Modifier.width(1.dp).height(22.dp).background(RevibeColors.Outline))
                Spacer(Modifier.width(12.dp))
                RevibeButton(
                    text = "Add ${preview.selectedCount} tracks",
                    onClick = vm::confirmSpotifyAccountImport,
                    enabled = !vm.spotifyDirectBusy && preview.selectedCount > 0,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SpotifyChooserFooter(vm: AppViewModel, total: Int) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(RevibeColors.Surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (vm.spotifyDirectBusy) {
                ImportProgressLine(
                    vm.spotifyDirectProgress.stage,
                    vm.spotifyDirectProgress.current,
                    vm.spotifyDirectProgress.total,
                )
                ImportProgressBar(vm.spotifyDirectProgress.current, vm.spotifyDirectProgress.total)
                Spacer(Modifier.height(8.dp))
            }
            vm.spotifyDirectError?.let { ImportError(it) }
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
                RevibeButton(
                    text = "Review ${vm.spotifySelectedUris.size} selected",
                    onClick = vm::reviewSpotifyPlaylists,
                    enabled = !vm.spotifyDirectBusy && vm.spotifySelectedUris.isNotEmpty(),
                )
            }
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
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text("$value", style = RevibeType.heading.copy(fontSize = 22.sp), color = accent)
        Spacer(Modifier.height(2.dp))
        Text(label, style = RevibeType.caption, color = RevibeColors.TextSecondary, maxLines = 2)
    }
}

@Composable
internal fun TextAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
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
