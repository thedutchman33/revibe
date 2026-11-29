package com.revibe.sync

import com.revibe.account.AccountState
import com.revibe.account.AuthApi
import com.revibe.account.AuthManager
import com.revibe.account.AuthSessionStore
import com.revibe.account.CloudConfig
import com.revibe.account.StoredSession
import com.revibe.data.JdbcLibraryStore
import com.revibe.model.MusicSourceId
import com.revibe.model.Track
import com.revibe.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Live account sync for the Windows stack: the real [JdbcLibraryStore],
 * [SyncEngine], GoTrue and PostgREST against the project in
 * REVIBE_SUPABASE_URL. It is the same code path the desktop client runs; the
 * only difference is that no window is opened.
 *
 * Set REVIBE_LIVE_ACCOUNT_EMAIL / REVIBE_LIVE_ACCOUNT_PASSWORD to a verified
 * test account. Without them the test is skipped rather than silently passing.
 */
class LiveDesktopCloudSyncTest {

    @Test
    fun `desktop store pushes a playlist like and history the phone can pull`() = runBlocking {
        val url = System.getenv("REVIBE_SUPABASE_URL").orEmpty()
        val key = System.getenv("REVIBE_SUPABASE_ANON_KEY").orEmpty()
        val email = System.getenv("REVIBE_LIVE_ACCOUNT_EMAIL").orEmpty()
        val password = System.getenv("REVIBE_LIVE_ACCOUNT_PASSWORD").orEmpty()
        assumeTrue(
            "Live account credentials are not configured",
            url.isNotBlank() && key.isNotBlank() && email.isNotBlank() && password.isNotBlank(),
        )

        val config = CloudConfig(url, key)
        assertTrue(config.isConfigured, config.validationError.orEmpty())
        val http = HttpClient(CIO) {
            expectSuccess = false
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }) }
            install(HttpTimeout) { requestTimeoutMillis = 30_000 }
        }
        val authApi = AuthApi(http, config, clientInfo = "revibe-desktop-live-test")
        val session = authApi.signIn(email.trim(), password)
        val auth = AuthManager(config, authApi, MemorySessionStore(session), now = System::currentTimeMillis)
        auth.restore()
        assertTrue(auth.state.value is AccountState.SignedIn, "live sign-in failed")

        val dir = Files.createTempDirectory("revibe-desktop-live").toFile()
        val store = JdbcLibraryStore(File(dir, "library.db"), Dispatchers.IO)
        val settings = SettingsRepository(store).also { it.load() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = SyncEngine(
            api = CloudSyncApi(http, config, clientInfo = "revibe-desktop-live-test"),
            auth = auth,
            store = store,
            settings = settings,
            deviceName = "Windows live test",
            platform = "Windows 11 · live test",
            scope = scope,
        )
        try {
            assertTrue(engine.claimLocalLibrary(), "library could not be linked to the account")

            val tag = UUID.randomUUID().toString().take(8)
            val track = Track(
                id = "ytm:track:live-$tag",
                title = "Desktop sync probe $tag",
                artist = "Revibe QA",
                album = "Live sync",
                durationMs = 180_000,
                source = MusicSourceId.YOUTUBE_MUSIC,
            )
            val playlist = store.createPlaylist("Desktop live $tag")
            assertEquals(playlist.id, store.playlist(playlist.id)?.id)
            store.addToPlaylist(playlist.id, track)
            store.addLikedTrack(track)
            store.recordPlay(track)

            assertTrue(engine.syncNow(), engine.status.value.message ?: "sync failed")
            assertEquals(0, engine.status.value.pendingChanges, "outbox was not drained")

            // Read back through a second CloudSyncApi, exactly as another device would.
            val reader = CloudSyncApi(http, config, clientInfo = "revibe-verify")
            val playlists = reader.pullPlaylists(session, null, 100, 0)
            val remote = playlists.firstOrNull { it.name == "Desktop live $tag" }
            assertTrue(remote != null, "playlist missing from the cloud")
            val entries = reader.pullPlaylistTracks(session, remote.id)
            assertEquals(listOf(track.id), entries.map { it.track_id })
            val likes = reader.pullLikes(session, null, 200, 0)
            assertTrue(likes.any { it.track_id == track.id && !it.deleted }, "like missing from the cloud")
            val history = reader.pullHistory(session, null, 100, 0)
            assertTrue(history.any { it.track_id == track.id }, "history missing from the cloud")
            println("LIVE_SYNC_OK playlist=${remote.id} track=${track.id}")
        } finally {
            scope.cancel()
            http.close()
        }
    }

    private class MemorySessionStore(private var value: StoredSession?) : AuthSessionStore {
        override suspend fun load(): StoredSession? = value
        override suspend fun save(session: StoredSession) {
            value = session
        }

        override suspend fun clear() {
            value = null
        }
    }
}
