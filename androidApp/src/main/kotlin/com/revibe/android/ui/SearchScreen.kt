package com.revibe.android.ui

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revibe.model.Album
import com.revibe.model.Artist
import com.revibe.model.SearchResults
import com.revibe.model.Track
import com.revibe.ui.AppViewModel
import com.revibe.ui.HomeCategory
import com.revibe.ui.theme.RevibeColors
import com.revibe.ui.theme.RevibeType

@Composable
fun SearchScreen(vm: AppViewModel) {
    val results = vm.searchResults
    val focusManager = LocalFocusManager.current

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
            Text(
                "Search",
                style = RevibeType.heading.copy(fontSize = 28.sp),
                color = RevibeColors.TextPrimary,
            )
            Text(
                "Find songs, albums, artists and playlists",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
        TextField(
            value = vm.searchQuery,
            onValueChange = vm::onSearchQueryChange,
            placeholder = { Text("Songs, albums, artists", color = RevibeColors.TextTertiary) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = RevibeColors.TextSecondary) },
            trailingIcon = {
                if (vm.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { vm.onSearchQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = RevibeColors.TextSecondary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focusManager.clearFocus()
                vm.submitSearch()
            }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = RevibeColors.SurfaceRaised,
                unfocusedContainerColor = RevibeColors.SurfaceRaised,
                focusedTextColor = RevibeColors.TextPrimary,
                unfocusedTextColor = RevibeColors.TextPrimary,
                cursorColor = RevibeColors.Accent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )

        when {
            vm.searchLoading -> SearchLoading()
            vm.searchError != null -> EmptyState(
                "Search failed",
                vm.searchError.orEmpty(),
                actionLabel = "Retry",
                onAction = { vm.submitSearch() },
            )

            results == null -> SearchLanding(
                vm,
                onPickRecent = { term ->
                    focusManager.clearFocus()
                    vm.onSearchQueryChange(term)
                    vm.submitSearch(term)
                },
                onPickGenre = { category ->
                    focusManager.clearFocus()
                    vm.searchGenre(genreQuery(category))
                },
            )

            results.isEmpty -> EmptyState(
                "No results for \"${vm.searchQuery}\"",
                "Try a different song, album or artist name.",
            )

            else -> SearchResults(vm, results)
        }
    }
}

@Composable
private fun SearchLanding(
    vm: AppViewModel,
    onPickRecent: (String) -> Unit,
    onPickGenre: (HomeCategory) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(top = 2.dp)) {
        if (vm.recentSearches.isNotEmpty()) {
            item("recent-searches-header") {
                SectionHeader("Recent searches", subtitle = "Tap to search again")
            }
            items(vm.recentSearches.take(4), key = { "recent:$it" }) { term ->
                RecentSearchRow(term) { onPickRecent(term) }
            }
        }
        item("browse-header") {
            SectionHeader("Browse all", subtitle = "Pick a mood or genre")
        }
        items(HomeCategory.entries.filter { it != HomeCategory.ALL }.chunked(2)) { row ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { category ->
                    GenreTile(category.label, Modifier.weight(1f)) { onPickGenre(category) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun RecentSearchRow(term: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(RevibeColors.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.History,
                contentDescription = null,
                tint = RevibeColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            term,
            style = RevibeType.body,
            color = RevibeColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = RevibeColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchResults(vm: AppViewModel, results: SearchResults) {
    val player by vm.playerState.collectAsState()
    val playingId = player.current?.id
    val tabs = listOf(
        "Songs" to results.tracks.size,
        "Albums" to results.albums.size,
        "Artists" to results.artists.size,
        "Playlists" to results.playlists.size,
    )
    LazyColumn(Modifier.fillMaxSize()) {
        item("results-label") {
            Text(
                "Results for \"${vm.searchQuery}\"",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        item("result-tabs") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tabs) { (label, count) ->
                    val index = tabs.indexOfFirst { it.first == label }
                    Chip(if (count > 0) "$label $count" else label, vm.searchTab == index) {
                        vm.selectSearchTab(index)
                    }
                }
            }
        }
        when (vm.searchTab) {
            0 -> if (results.tracks.isEmpty()) {
                item("no-songs") { SearchTabEmpty("songs") }
            } else {
                items(results.tracks, key = { "track:${it.id}" }) { track ->
                    SearchTrackRow(vm, track, playing = track.id == playingId)
                }
            }

            1 -> if (results.albums.isEmpty()) {
                item("no-albums") { SearchTabEmpty("albums") }
            } else {
                items(results.albums, key = { "album:${it.id}" }) { album ->
                    SearchAlbumRow(vm, album)
                }
            }

            2 -> if (results.artists.isEmpty()) {
                item("no-artists") { SearchTabEmpty("artists") }
            } else {
                items(results.artists, key = { "artist:${it.id}" }) { artist ->
                    SearchArtistRow(vm, artist)
                }
            }

            else -> if (results.playlists.isEmpty()) {
                item("no-playlists") { SearchTabEmpty("playlists") }
            } else {
                items(results.playlists, key = { "playlist:${it.id}" }) { playlist ->
                    SearchAlbumRow(vm, playlist)
                }
            }
        }
        if (vm.searchHasMore) {
            item("search-load-more") { SearchLoadMore(vm) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun SearchLoadMore(vm: AppViewModel) {
    // The footer only exists while the active tab has a continuation, so it
    // loads as the list approaches the bottom and disappears at the end.
    LaunchedEffect(vm.searchTab, vm.searchResults) { vm.loadMoreSearch() }
    Box(
        Modifier.fillMaxWidth().padding(vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (vm.searchMoreLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = RevibeColors.Accent,
                strokeWidth = 2.dp,
            )
        } else {
            Text(
                "Scroll for more",
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
            )
        }
    }
}

@Composable
private fun SearchTabEmpty(kind: String) {
    EmptyState(
        "No $kind here",
        "Try another tab or a different search.",
    )
}

@Composable
private fun SearchTrackRow(vm: AppViewModel, track: Track, playing: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (playing) RevibeColors.Accent.copy(alpha = 0.08f) else Color.Transparent)
            .clickable { playSearchTrack(vm, track) }
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(
            track.artworkUrl,
            vm.artworkLoader,
            Modifier.size(52.dp),
            cornerRadius = 5.dp,
            placeholderSeed = track.title,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = RevibeType.body.copy(fontWeight = FontWeight.Medium),
                color = if (playing) RevibeColors.Accent else RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (playing) "Playing · ${track.artist}" else "Song · ${track.artist}",
                style = RevibeType.caption,
                color = if (playing) RevibeColors.Accent.copy(alpha = 0.78f) else RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { vm.toggleLike(track) }, modifier = Modifier.size(38.dp)) {
            Icon(
                if (vm.isLiked(track.id)) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (vm.isLiked(track.id)) "Remove from Liked Songs" else "Add to Liked Songs",
                tint = if (vm.isLiked(track.id)) RevibeColors.Accent else RevibeColors.TextTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = { vm.addToPlaylistTrack = track }, modifier = Modifier.size(38.dp)) {
            Icon(
                Icons.Rounded.AddCircleOutline,
                contentDescription = "Add to playlist",
                tint = RevibeColors.TextSecondary,
                modifier = Modifier.size(23.dp),
            )
        }
    }
}

@Composable
private fun SearchAlbumRow(vm: AppViewModel, album: Album) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.openAlbum(album) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(album.artworkUrl, vm.artworkLoader, Modifier.size(54.dp), cornerRadius = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                album.title,
                style = RevibeType.bodyStrong,
                color = RevibeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(album.artist)
                    append(if (album.isPlaylist) " · Playlist" else " · Album")
                },
                style = RevibeType.caption,
                color = RevibeColors.TextTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = RevibeColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchArtistRow(vm: AppViewModel, artist: Artist) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.openArtist(artist.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevibeArtworkFill(artist.imageUrl, vm.artworkLoader, Modifier.size(54.dp), circular = true)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(artist.name, style = RevibeType.bodyStrong, color = RevibeColors.TextPrimary, maxLines = 1)
            Text("Artist", style = RevibeType.caption, color = RevibeColors.TextTertiary)
        }
        Icon(
            Icons.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = RevibeColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchLoading() {
    Column(Modifier.fillMaxSize().padding(top = 10.dp)) {
        repeat(7) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(RevibeColors.SurfaceRaised),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(end = 48.dp)) {
                    Box(
                        Modifier.fillMaxWidth(0.7f).height(13.dp).clip(RoundedCornerShape(4.dp))
                            .background(RevibeColors.SurfaceRaised),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth(0.45f).height(11.dp).clip(RoundedCornerShape(4.dp))
                            .background(RevibeColors.SurfaceRaised),
                    )
                }
            }
        }
    }
}

private fun genreQuery(category: HomeCategory): String = when (category) {
    HomeCategory.BOLLYWOOD -> "bollywood hits"
    HomeCategory.GLOBAL_POP -> "pop hits"
    HomeCategory.INDIE -> "indie"
    HomeCategory.NINETIES -> "90s songs"
    HomeCategory.PUNJABI -> "punjabi hits"
    HomeCategory.LOFI -> "lofi chill"
    HomeCategory.ALL -> "music"
}

private fun playSearchTrack(vm: AppViewModel, track: Track) {
    // Match the desktop Top-matches context: the leading results form the queue,
    // while a row further down starts its own Up next radio. Queuing the whole
    // results page pulled unrelated (often English) tracks into the queue.
    val results = vm.searchResults?.tracks.orEmpty()
    val top = results.take(4)
    val context = if (top.any { it.id == track.id }) top else listOf(track)
    vm.play(track, context, "Search")
}

@Composable
private fun GenreTile(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color.hsv((label.hashCode() and 0xFF) / 255f * 360f, 0.55f, 0.55f),
                        Color.hsv(((label.hashCode() and 0xFF) / 255f * 360f + 24f) % 360f, 0.6f, 0.3f),
                    ),
                ),
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Column(Modifier.align(Alignment.BottomStart)) {
            Text(
                label,
                style = RevibeType.title.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Explore",
                style = RevibeType.caption.copy(fontSize = 11.sp),
                color = Color.White.copy(alpha = 0.72f),
            )
        }
    }
}
