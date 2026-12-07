package com.revibe.catalog

import com.revibe.model.Album
import com.revibe.model.AlbumDetail
import com.revibe.model.Artist
import com.revibe.model.ArtistDetail
import com.revibe.model.MusicSourceId
import com.revibe.model.Track
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogRepositoryTest {

    private object NoKnowledge : ArtistKnowledgeSource {
        override suspend fun biography(artistName: String): ArtistKnowledge? = null
    }

    private class FakeCatalogSource(
        private val details: Map<String, AlbumDetail>,
    ) : CatalogSource {
        override val id = MusicSourceId.YOUTUBE_MUSIC
        override val displayName = "Fake"
        override val idPrefix = "ytm:"

        override suspend fun searchTracks(query: String, market: String, limit: Int): List<Track> = emptyList()
        override suspend fun searchAlbums(query: String, market: String, limit: Int): List<Album> = emptyList()
        override suspend fun searchArtists(query: String, market: String, limit: Int): List<Artist> = emptyList()
        override suspend fun album(albumId: String, market: String): AlbumDetail = details.getValue(albumId)
        override suspend fun artist(artistId: String, market: String): ArtistDetail = error("unused")
        override suspend fun albumsForArtist(artistId: String, market: String, limit: Int): List<Album> = emptyList()
        override suspend fun tracksForArtist(
            artistId: String,
            artistName: String,
            market: String,
            limit: Int,
        ): List<Track> = emptyList()
    }

    private fun album(id: String, playlist: Boolean = false): Album = Album(
        id = id,
        title = id,
        artist = "Artist",
        isPlaylist = playlist,
    )

    private fun detail(id: String, tracks: Int, playlist: Boolean = false): AlbumDetail = AlbumDetail(
        album = album(id, playlist),
        tracks = (1..tracks).map { index ->
            Track(
                id = "ytm:track:$id-$index",
                title = "Track $index",
                artist = "Artist",
                album = id,
                durationMs = 1_000,
            )
        },
    )

    @Test
    fun `keeps only albums and playlists with more than fifteen real tracks`() = runBlocking {
        val candidates = listOf(
            album("album-16"),
            album("album-15"),
            album("playlist-20", playlist = true),
            album("playlist-3", playlist = true),
        )
        val repository = CatalogRepository(
            FakeCatalogSource(
                mapOf(
                    "album-16" to detail("album-16", 16),
                    "album-15" to detail("album-15", 15),
                    "playlist-20" to detail("playlist-20", 20, playlist = true),
                    "playlist-3" to detail("playlist-3", 3, playlist = true),
                ),
            ),
            NoKnowledge,
        )

        val filtered = repository.albumsWithMoreThanTracks(candidates, minExclusive = 15, market = "IN")

        assertEquals(listOf("album-16", "playlist-20"), filtered.map { it.id })
        assertEquals(listOf(16, 20), filtered.map { it.trackCount })
        assertTrue(filtered.single { it.id == "playlist-20" }.isPlaylist)
    }
}
