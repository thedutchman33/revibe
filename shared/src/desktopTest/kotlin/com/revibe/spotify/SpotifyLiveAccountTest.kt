package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opt-in live account check. Set REVIBE_SPOTIFY_LIVE_SP_DC to a real sp_dc
 * session cookie; the test signs in, loads the library and prints playlist
 * names and counts (never the cookie).
 *
 * Spotify may deny a session with "Usage of this endpoint is not permitted…";
 * in that case the test is skipped with the platform's own reason instead of
 * reporting a Revibe failure.
 */
class SpotifyLiveAccountTest {
    @Test
    fun `live account signs in and loads playlists`() = runBlocking {
        val spDc = System.getenv("REVIBE_SPOTIFY_LIVE_SP_DC")?.trim().orEmpty()
        assumeTrue("REVIBE_SPOTIFY_LIVE_SP_DC is not set", spDc.isNotEmpty())
        val config = SpotifyConfig(engineFactory = CIO)
        val http = HttpClient(CIO) { expectSuccess = false; followRedirects = false }
        var stored: String? = null
        val manager =
            SpotifyImportManager(
                clientFactory = { SpotifyClient(config, http, SpotifyAuth(http, config)) },
                loadStoredSession = { stored },
                saveStoredSession = { stored = it },
            )
        try {
            val signInError = runCatching { manager.authenticate(spDc) }.exceptionOrNull()
            if (signInError is SpotifyAuthException && signInError.message?.contains("not permitted") == true) {
                assumeTrue("Spotify denied this web-player session: ${signInError.message}", false)
            }
            if (signInError != null) throw signInError

            val playlists = manager.loadPlaylists()
            println(
                "LIVE_ACCOUNT authenticated=${manager.authenticated.value} playlists=${playlists.size} " +
                    "first=${playlists.firstOrNull()?.name} liked=${playlists.firstOrNull()?.source}",
            )
            assertTrue(manager.authenticated.value, "the session was not accepted")
            assertTrue(playlists.isNotEmpty(), "Spotify returned an empty playlist library")
            assertTrue(stored.orEmpty().isNotBlank(), "the session was not persisted")
        } finally {
            manager.close()
            http.close()
        }
    }
}
