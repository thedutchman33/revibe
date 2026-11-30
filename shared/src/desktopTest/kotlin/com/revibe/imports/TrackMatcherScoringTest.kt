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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackMatcherScoringTest {

    @Test
    fun `spotify soundtrack suffix no longer suppresses a match`() = runBlocking {
        val catalog = CountingCatalog(
            listOf(track("silsila", "Silsila Ye Chahat Ka", "Shreya Ghoshal", "Devdas")),
        )
        val matcher = TrackMatcher(CatalogRepository(catalog, EmptyKnowledge))
        val matched = matcher.match(
            SourceTrack(
                position = 1,
                title = "Silsila Ye Chahat Ka - From \"Devdas\"",
                artist = "Shreya Ghoshal",
                album = "Devdas (Original Motion Picture Soundtrack)",
                durationMs = 300_000,
            ),
            "IN",
        )

        assertEquals(MatchStatus.MATCHED, matched.status)
        assertEquals("ytm:silsila", matched.track?.id)
        assertTrue(matched.confidence > 0.9f, "confidence was ${matched.confidence}")
    }

    @Test
    fun `artist named in the video title counts when the catalog artist is a label`() = runBlocking {
        val catalog = CountingCatalog(
            listOf(track("silsila", "Silsila Ye Chahat Ka | Shreya Ghoshal", "T-Series", "Devdas")),
        )
        val matcher = TrackMatcher(CatalogRepository(catalog, EmptyKnowledge))
        val matched = matcher.match(
            SourceTrack(
                position = 1,
                title = "Silsila Ye Chahat Ka",
                artist = "Shreya Ghoshal",
                album = "Devdas",
                durationMs = 300_000,
            ),
            "IN",
        )

        assertEquals(MatchStatus.MATCHED, matched.status)
        assertTrue(matched.confidence > 0.85f, "confidence was ${matched.confidence}")
    }

    @Test
    fun `one letter artist spelling and a longer video still match`() = runBlocking {
        val catalog = CountingCatalog(
            listOf(
                Track(
                    id = "ytm:silsila-video",
                    title = "Silsila Ye Chahat Ka (From \"Devdas\")",
                    artist = "Shreya Ghosal",
                    album = "Devdas",
                    durationMs = 327_000,
                    source = MusicSourceId.YOUTUBE_MUSIC,
                ),
            ),
        )
        val matcher = TrackMatcher(CatalogRepository(catalog, EmptyKnowledge))
        val matched = matcher.match(
            SourceTrack(
                position = 1,
                title = "Silsila Ye Chahat Ka - From \"Devdas\"",
                artist = "Shreya Ghoshal",
                album = "Devdas (Original Motion Picture Soundtrack)",
                durationMs = 302_000,
            ),
            "IN",
        )

        assertEquals(MatchStatus.MATCHED, matched.status)
        assertTrue(matched.confidence > 0.85f, "confidence was ${matched.confidence}")
    }

    @Test
    fun `remix wording still scores below the studio recording`() = runBlocking {
        val catalog = CountingCatalog(
            listOf(
                track("plain", "Kesariya", "Arijit Singh", "Brahmastra"),
                track("remix", "Kesariya (Remix)", "Arijit Singh", "Brahmastra"),
            ),
        )
        val matcher = TrackMatcher(CatalogRepository(catalog, EmptyKnowledge))
        val scored = matcher.matchAll(
            SourceTrack(position = 1, title = "Kesariya", artist = "Arijit Singh", durationMs = 268_000),
            catalog.tracks,
        )

        val plain = scored.first { it.first.id == "ytm:plain" }.second
        val remix = scored.first { it.first.id == "ytm:remix" }.second
        assertTrue(plain > remix, "plain=$plain remix=$remix")
    }

    @Test
    fun `saved match bypasses the catalog`() = runBlocking {
        val catalog = CountingCatalog(emptyList())
        val matcher = TrackMatcher(CatalogRepository(catalog, EmptyKnowledge))
        val source = SourceTrack(position = 1, title = "Kesariya", artist = "Arijit Singh", durationMs = 268_000)
        val savedTrack = track("plain", "Kesariya", "Arijit Singh", "Brahmastra")

        val matched = matcher.match(
            source,
            "IN",
            SavedMatch(matcher.sourceKey(source), savedTrack, 0.97f, "Saved earlier."),
        )

        assertEquals(MatchStatus.MATCHED, matched.status)
        assertEquals(savedTrack.id, matched.track?.id)
        assertEquals(0, catalog.calls.get(), "Saved matches must not search the catalog")
    }

    private fun track(id: String, title: String, artist: String, album: String) = Track(
        id = "ytm:$id",
        title = title,
        artist = artist,
        album = album,
        durationMs = 300_000,
        source = MusicSourceId.YOUTUBE_MUSIC,
    )

    private class CountingCatalog(val tracks: List<Track>) : CatalogSource {
        val calls = AtomicInteger()
        override val id = MusicSourceId.YOUTUBE_MUSIC
        override val displayName = "Test catalog"
        override val idPrefix = "ytm:"
        override suspend fun searchTracks(query: String, market: String, limit: Int): List<Track> {
            calls.incrementAndGet()
            return tracks
        }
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
