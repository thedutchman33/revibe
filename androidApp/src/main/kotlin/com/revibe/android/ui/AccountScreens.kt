package com.revibe.android.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.imports.ImportProgress
import com.revibe.ui.AppViewModel
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

private fun ImportProgress.fractionOrZero(): Float = if (total <= 0) 0f else (current.toFloat() / total).coerceIn(0f, 1f)

@Composable
fun PlaylistImportScreen(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DetailTopBar("Import playlist") { vm.leaveImportScreens() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Text(
                    "Bring a playlist from TuneMyMusic, or import a CSV, TXT, M3U or XSPF export you already have.",
                    style = RevibeType.body,
                    color = RevibeColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "1. Open TuneMyMusic and export the playlist as a CSV file.\n2. Come back here and choose that file.",
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { vm.choosePlaylistImportFile() },
                    enabled = !vm.playlistImportBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = RevibeColors.Accent, contentColor = RevibeColors.OnAccent),
                ) { Text("Choose exported file") }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://www.tunemymusic.com/"),
                                ),
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RevibeColors.SurfaceRaised, contentColor = RevibeColors.TextPrimary),
                ) { Text("Open TuneMyMusic in browser") }
                Spacer(Modifier.height(8.dp))
                Text(
                    vm.playlistImportProgress.stage,
                    style = RevibeType.caption,
                    color = RevibeColors.TextTertiary,
                )
                if (vm.playlistImportBusy && vm.playlistImportProgress.total > 0) {
                    LinearProgress(vm.playlistImportProgress.fractionOrZero())
                }
                vm.playlistImportFileName?.let {
                    Text("File: $it", style = RevibeType.caption, color = RevibeColors.TextTertiary)
                }
                vm.playlistImportError?.let {
                    Text(it, style = RevibeType.caption, color = RevibeColors.Danger, modifier = Modifier.padding(top = 6.dp))
                }
            }
            vm.playlistImportPreview?.let { preview ->
                item {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${preview.matchedCount} matched · ${preview.unmatchedCount} unmatched",
                        style = RevibeType.title,
                        color = RevibeColors.TextPrimary,
                    )
                    OutlinedTextField(
                        value = vm.playlistImportName,
                        onValueChange = { vm.playlistImportName = it },
                        label = { Text("Playlist name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                    Button(
                        onClick = { vm.confirmPlaylistImport() },
                        enabled = !vm.playlistImportBusy && preview.selectedCount > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = RevibeColors.Accent, contentColor = RevibeColors.OnAccent),
                    ) { Text("Import ${preview.selectedCount} songs") }
                }
                items(preview.tracks.withIndex().toList(), key = { it.index }) { indexed ->
                    val item = indexed.value
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { vm.togglePlaylistImportTrack(indexed.index) }
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(CircleShape).background(
                                if (item.selected) RevibeColors.Accent else RevibeColors.SurfaceRaised,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.selected) {
                                Text("✓", color = RevibeColors.OnAccent, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.size(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.track?.title ?: item.source.title,
                                style = RevibeType.bodyStrong,
                                color = RevibeColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val matchedTrack = item.track
                            Text(
                                "${item.status.label}${if (matchedTrack != null) " · ${matchedTrack.artist}" else ""}",
                                style = RevibeType.caption,
                                color = RevibeColors.TextTertiary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                item {
                    vm.playlistImportSummary?.let { summary ->
                        Text(
                            "Imported ${summary.tracksAdded} tracks into ${summary.playlistName ?: "your playlist"}.",
                            style = RevibeType.bodyStrong,
                            color = RevibeColors.Accent,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                        Button(onClick = { vm.openImportedPlaylist() }) { Text("Open playlist") }
                    }
                }
            }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}

@Composable
fun SpotifyImportScreen(vm: AppViewModel) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DetailTopBar("Import from Spotify") { vm.leaveImportScreens() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Text(
                    "Request your data from Spotify, upload the ZIP here, and ReVibe matches it against YouTube Music. Nothing is uploaded except the catalog searches needed to match songs.",
                    style = RevibeType.body,
                    color = RevibeColors.TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { vm.chooseSpotifyArchive() },
                    enabled = !vm.spotifyImportBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = RevibeColors.Accent, contentColor = RevibeColors.OnAccent),
                ) { Text("Choose Spotify ZIP") }
                Spacer(Modifier.height(8.dp))
                Text(vm.spotifyImportProgress.stage, style = RevibeType.caption, color = RevibeColors.TextTertiary)
                if (vm.spotifyImportBusy && vm.spotifyImportProgress.total > 0) {
                    LinearProgress(vm.spotifyImportProgress.fractionOrZero())
                }
                vm.spotifyImportError?.let {
                    Text(it, style = RevibeType.caption, color = RevibeColors.Danger, modifier = Modifier.padding(top = 6.dp))
                }
            }
            vm.spotifyArchiveMatches?.let { matched ->
                item {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "${matched.playlists.size} playlists · ${matched.likedTracks.size} liked songs · ${matched.albums.size} albums · ${matched.artists.size} artists · ${matched.history.size} history rows",
                        style = RevibeType.body,
                        color = RevibeColors.TextPrimary,
                    )
                    Text(
                        "${matched.unmatchedCount} songs could not be matched exactly",
                        style = RevibeType.caption,
                        color = RevibeColors.TextTertiary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Review unmatched", vm.spotifyIncludeReview) { vm.setIncludeSpotifyReview(!vm.spotifyIncludeReview) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { vm.confirmSpotifyImport() },
                        enabled = !vm.spotifyImportBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = RevibeColors.Accent, contentColor = RevibeColors.OnAccent),
                    ) { Text("Import everything") }
                }
            }
            item {
                vm.spotifyImportSummary?.let { summary ->
                    Column(Modifier.padding(vertical = 12.dp)) {
                        Text("Spotify import complete", style = RevibeType.title, color = RevibeColors.Accent)
                        Text(
                            "${summary.tracksAdded} tracks · ${summary.likedTracksAdded} likes · ${summary.albumsAdded} albums · ${summary.artistsAdded} artists · ${summary.historyAdded} history rows",
                            style = RevibeType.caption,
                            color = RevibeColors.TextSecondary,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(30.dp)) }
        }
    }
}
