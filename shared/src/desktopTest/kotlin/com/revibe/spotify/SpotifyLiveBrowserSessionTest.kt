package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opt-in live check for the BitChord-style WebView2 harvest. Pass the helper's
 * JSON payload in REVIBE_SPOTIFY_LIVE_SESSION; the test never prints the cookie
 * or token, only playlist names and counts.
 */
class SpotifyLiveBrowserSessionTest {
    @Test
    fun `harvested browser session loads the spotify library`() = runBlocking {
        val payload = System.getenv("REVIBE_SPOTIFY_LIVE_SESSION")?.trim().orEmpty()
        assumeTrue("REVIBE_SPOTIFY_LIVE_SESSION is not set", payload.isNotEmpty())
        val browser = spotifyBrowserSessionFromHelperPayload(payload)
        assumeTrue("the helper payload had no harvested session", browser != null)
        val config = SpotifyConfig(engineFactory = CIO)
        val http = createSpotifyHttp(config)
        var stored: String? = null
        val manager =
            SpotifyImportManager(
                clientFactory = { SpotifyClient(config, http, SpotifyAuth(http, config)) },
                loadStoredSession = { stored },
                saveStoredSession = { stored = it },
            )
        try {
            manager.authenticate(browser!!)
            val playlists = manager.loadPlaylists()
            println(
                "LIVE_BROWSER authenticated=${manager.authenticated.value} playlists=${playlists.size} " +
                    "first=${playlists.firstOrNull()?.name} liked=${playlists.firstOrNull()?.source}",
            )
            assertTrue(manager.authenticated.value, "the harvested session was not accepted")
            assertTrue(playlists.isNotEmpty(), "Spotify returned an empty playlist library")
            assertTrue(stored.orEmpty().isNotBlank(), "the session was not persisted")

            val target = playlists.firstOrNull { it.source == SpotifyPlaylistSource.PLAYLIST }
            if (target != null) {
                val probe = SpotifyClient.create(config)
                try {
                    probe.loginWithBrowserSession(browser!!)
                    val tracks = probe.playlistTracks(target.uri, maxTracks = 5)
                    println(
                        "LIVE_BROWSER_TRACKS playlist=${target.name} tracks=${tracks.size} " +
                            "first=${tracks.firstOrNull()?.name}",
                    )
                    assertTrue(tracks.isNotEmpty(), "Spotify returned an empty playlist")
                } finally {
                    probe.close()
                }
            }
        } finally {
            manager.close()
            http.close()
        }
    }
}
