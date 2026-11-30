package com.revibe.imports

import com.revibe.catalog.ArtistKnowledge
import com.revibe.catalog.ArtistKnowledgeSource
import com.revibe.catalog.CatalogRepository
import com.revibe.catalog.CatalogSource
import com.revibe.model.Album
import com.revibe.model.AlbumDetail
import com.revibe.model.Artist
import com.revibe.model.ArtistDetail
import com.revibe.model.MusicSourceId
import com.revibe.model.SearchResults
import com.revibe.model.Track
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportParsingTest {

    @Test
    fun `matcher rejects random first results and respects recording versions`() = runBlocking {
        val tracks = listOf(
            track("unrelated", "Unrelated Song", "Other Artist"),
            track("live", "Kesariya (Live)", "Arijit Singh"),
            track("studio", "Kesariya", "Arijit Singh"),
            track("blinding", "Blinding Lights", "The Weeknd"),
            track("hindi", "तुम ही हो", "Arijit Singh"),
        )
        val catalog = CatalogRepository(FakeCatalog(tracks), EmptyKnowledge)
        val matcher = TrackMatcher(catalog)

        val exact = matcher.match(SourceTrack(1, "Blinding Lights", "The Weeknd"), "IN")
        assertEquals(MatchStatus.MATCHED, exact.status)
        assertEquals("ytm:track:blinding", exact.track?.id)

        val hindi = matcher.match(SourceTrack(1, "तुम ही हो", "Arijit Singh"), "IN")
        assertEquals(MatchStatus.MATCHED, hindi.status)

        val live = matcher.match(SourceTrack(1, "Kesariya (Live)", "Arijit Singh"), "IN")
        assertEquals("ytm:track:live", live.track?.id)
        assertTrue(live.status == MatchStatus.MATCHED || live.status == MatchStatus.NEEDS_REVIEW)

        val missing = matcher.match(SourceTrack(1, "Completely Different", "Nobody"), "IN")
        assertEquals(MatchStatus.UNMATCHED, missing.status)
        assertEquals(null, missing.track)
    }

    private fun track(id: String, title: String, artist: String) = Track(
        id = "ytm:track:$id",
        title = title,
        artist = artist,
        album = if (id == "blinding") "After Hours" else "Album",
        durationMs = 200_000,
    )

    private class FakeCatalog(private val tracks: List<Track>) : CatalogSource {
        override val id = MusicSourceId.YOUTUBE_MUSIC
        override val displayName = "Test catalog"
        override val idPrefix = "ytm:"
        override suspend fun searchTracks(query: String, market: String, limit: Int): List<Track> = tracks
        override suspend fun searchAlbums(query: String, market: String, limit: Int): List<Album> = emptyList()
        override suspend fun searchArtists(query: String, market: String, limit: Int) = emptyList<Artist>()
        override suspend fun searchAll(query: String, market: String, limit: Int) =
            SearchResults(query, tracks = tracks)
        override suspend fun album(albumId: String, market: String): AlbumDetail = error("unused")
        override suspend fun artist(artistId: String, market: String): ArtistDetail = error("unused")
        override suspend fun albumsForArtist(artistId: String, market: String, limit: Int): List<Album> = emptyList()
        override suspend fun tracksForArtist(artistId: String, artistName: String, market: String, limit: Int): List<Track> = emptyList()
    }

    private object EmptyKnowledge : ArtistKnowledgeSource {
        override suspend fun biography(artistName: String): ArtistKnowledge? = null
    }
}
