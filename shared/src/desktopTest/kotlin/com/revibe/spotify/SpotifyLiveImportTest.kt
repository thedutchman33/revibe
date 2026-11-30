package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opt-in live check. Set REVIBE_SPOTIFY_LIVE_PLAYLIST to a public Spotify
 * playlist or album URL to exercise the real embed and paging endpoints.
 */
class SpotifyLiveImportTest {
    @Test
    fun `live public playlist imports`() = runBlocking {
        val url = System.getenv("REVIBE_SPOTIFY_LIVE_PLAYLIST")?.trim().orEmpty()
        assumeTrue("REVIBE_SPOTIFY_LIVE_PLAYLIST is not set", url.isNotEmpty())
        val http = HttpClient(CIO) { expectSuccess = false }
        try {
            val playlist = SpotifyLinkImporter(http).loadPlaylist(url)
            println(
                "LIVE_IMPORT uri=${playlist.uri} name=${playlist.name} tracks=${playlist.tracks.size} " +
                    "first=${playlist.tracks.firstOrNull()?.title} artist=${playlist.tracks.firstOrNull()?.artist}",
            )
            assertTrue(playlist.tracks.isNotEmpty(), "Spotify returned no tracks")
            assertTrue(playlist.name.isNotBlank(), "Spotify returned no playlist name")
        } finally {
            http.close()
        }
    }
}
