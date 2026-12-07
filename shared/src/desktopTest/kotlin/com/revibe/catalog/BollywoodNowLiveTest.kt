package com.revibe.catalog

import com.revibe.youtube.YouTubeTestHarness
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

class BollywoodNowLiveTest {

    private object NoKnowledge : ArtistKnowledgeSource {
        override suspend fun biography(artistName: String): ArtistKnowledge? = null
    }

    @Test
    fun `bollywood right now keeps only long albums and playlists`() = runBlocking {
        val repository = CatalogRepository(YouTubeTestHarness.source, NoKnowledge)
        val results = repository.search("bollywood hits", "IN")
        val candidates = (results.albums + results.playlists).distinctBy { it.id }
        assertTrue(candidates.isNotEmpty(), "Live Bollywood search returned no candidates")

        val filtered = repository.albumsWithMoreThanTracks(candidates, minExclusive = 15, market = "IN")
        println(
            "BOLLYWOOD_NOW candidates=${candidates.size} kept=" + filtered.joinToString(" | ") { album ->
                "${album.title} (${if (album.isPlaylist) "playlist" else "album"}, ${album.trackCount})"
            },
        )

        assertTrue(filtered.isNotEmpty(), "No Bollywood album or playlist has more than 15 tracks")
        assertTrue(filtered.all { it.trackCount > 15 }, "A short release reached the Bollywood shelf")
    }
}
