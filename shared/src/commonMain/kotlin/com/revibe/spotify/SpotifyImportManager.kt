package com.revibe.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Owns the signed-in Spotify session and loads playlists for import.
 * Mirrors Metrolist's `SpotifyImportManager` (GPL-3.0), with suspending
 * persistence so Revibe's SQLite-backed settings can hold the session.
 */
class SpotifyImportManager(
    private val clientFactory: () -> SpotifyClient,
    private val loadStoredSession: suspend () -> String?,
    private val saveStoredSession: suspend (String) -> Unit,
) {
    private val mutex = Mutex()
    private var client: SpotifyClient? = null
    private var generation = 0L
    private var closed = false

    private val _authenticated = MutableStateFlow(false)
    val authenticated: StateFlow<Boolean> = _authenticated.asStateFlow()

    suspend fun authenticate(spDc: String) {
        require(spDc.isNotBlank()) { "Spotify login did not return a session cookie." }
        authenticateWith { it.loginWithSession(spDc) }
    }

    /** Uses the token the real web player minted instead of forging `/api/token`. */
    suspend fun authenticate(browser: SpotifyBrowserSession) {
        require(browser.spDc.isNotBlank()) { "Spotify login did not return a session cookie." }
        authenticateWith { it.loginWithBrowserSession(browser) }
    }

    private suspend fun authenticateWith(login: suspend (SpotifyClient) -> Unit) {
        val generation =
            mutex.withLock {
                check(!closed) { "Spotify import is closed." }
                ++this.generation
            }
        val candidate = clientFactory()
        try {
            login(candidate)
            val previous =
                mutex.withLock {
                    check(!closed && generation == this.generation) {
                        "Spotify authentication was superseded."
                    }
                    val old = client
                    saveStoredSession(sessionJson.encodeToString(candidate.session))
                    client = candidate
                    _authenticated.value = true
                    old
                }
            previous?.close()
        } catch (error: CancellationException) {
            candidate.close()
            throw error
        } catch (error: Exception) {
            candidate.close()
            throw error
        }
    }

    suspend fun restorePersistedSession(): Boolean {
        val generation = mutex.withLock {
            if (client != null) return true
            this.generation
        }
        val stored = loadStoredSession()?.takeIf(String::isNotBlank) ?: return false
        val session =
            runCatching { sessionJson.decodeFromString<SpotifySession>(stored) }.getOrElse {
                clearStoredSessionIfCurrent(generation)
                return false
            }
        if (!session.hasLoginCookie) {
            clearStoredSessionIfCurrent(generation)
            return false
        }
        val candidate = clientFactory()
        try {
            candidate.attachSession(session)
            candidate.ensureAuth()
            val installed =
                mutex.withLock {
                    if (closed || generation != this.generation || client != null) {
                        false
                    } else {
                        saveStoredSession(sessionJson.encodeToString(candidate.session))
                        client = candidate
                        _authenticated.value = true
                        true
                    }
                }
            if (!installed) {
                candidate.close()
                return false
            }
            return true
        } catch (error: CancellationException) {
            candidate.close()
            throw error
        } catch (error: SpotifySessionExpiredException) {
            candidate.close()
            clearStoredSessionIfCurrent(generation)
            return false
        } catch (_: Exception) {
            candidate.close()
            return false
        }
    }

    suspend fun logout() {
        val previous =
            mutex.withLock {
                generation++
                client.also {
                    client = null
                    saveStoredSession("")
                    _authenticated.value = false
                }
            }
        previous?.close()
    }

    fun close() {
        closed = true
        val closing = client
        client = null
        _authenticated.value = false
        closing?.close()
    }

    suspend fun loadPlaylists(): List<SpotifyPlaylistMeta> =
        withAuthenticatedClient { active ->
            active.listPlaylists().also { persistSession(active) }
        }

    suspend fun loadPlaylist(
        playlist: SpotifyPlaylistMeta,
        onTrackProgress: ((loaded: Int, total: Int) -> Unit)? = null,
    ): SpotifyLoadedPlaylist =
        withAuthenticatedClient { active ->
            val tracks =
                when (playlist.source) {
                    SpotifyPlaylistSource.LIKED_SONGS ->
                        active.likedSongs(MAX_IMPORT_TRACKS + 1, onProgress = onTrackProgress)

                    SpotifyPlaylistSource.PLAYLIST ->
                        active.playlistTracks(
                            playlist.uri,
                            MAX_IMPORT_TRACKS + 1,
                            onProgress = onTrackProgress,
                        )
                }
            persistSession(active)
            val importTracks = tracksForImport(tracks.take(MAX_IMPORT_TRACKS))
            check(importTracks.isNotEmpty()) { "This Spotify playlist has no importable tracks." }
            SpotifyLoadedPlaylist(
                uri = playlist.uri,
                name = playlist.name,
                description = playlist.description,
                image = playlist.image,
                tracks = importTracks,
                reachedTrackLimit = tracks.size > MAX_IMPORT_TRACKS,
            )
        }

    suspend fun loadPlaylistsForImport(
        playlists: List<SpotifyPlaylistMeta>,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
        onTrackProgress: ((playlistIndex: Int, totalPlaylists: Int, loaded: Int, total: Int) -> Unit)? = null,
        onError: ((playlist: SpotifyPlaylistMeta, error: Exception) -> Unit)? = null,
    ): SpotifyLoadedPlaylists {
        val selected = playlistsForImport(playlists)
        require(selected.isNotEmpty()) { "Choose at least one Spotify playlist." }
        val loaded = mutableListOf<SpotifyLoadedPlaylist>()
        var failed = 0
        val failures = mutableListOf<SpotifyPlaylistFailure>()
        selected.forEachIndexed { index, playlist ->
            onProgress(index + 1, selected.size)
            try {
                loaded +=
                    loadPlaylist(playlist) { current, total ->
                        onTrackProgress?.invoke(index + 1, selected.size, current, total)
                    }
            } catch (error: CancellationException) {
                throw error
            } catch (error: SpotifyAuthException) {
                throw error
            } catch (error: Exception) {
                failed++
                failures += SpotifyPlaylistFailure(
                    playlist.name,
                    error.message ?: error::class.simpleName.orEmpty(),
                )
                onError?.invoke(playlist, error)
            }
            if (loaded.sumOf { it.tracks.size } > MAX_PLAYLIST_TRACKS) {
                throw SpotifyException("The selected playlists exceed the 100,000 track import limit.")
            }
        }
        check(loaded.isNotEmpty()) { "The selected Spotify playlists have no importable tracks." }
        return SpotifyLoadedPlaylists(loaded, failed, failures)
    }

    private suspend fun authenticatedClient(): SpotifyClient {
        mutex.withLock { client }?.let { return it }
        restorePersistedSession()
        return mutex.withLock { client } ?: throw SpotifyAuthException("Sign in to Spotify first.")
    }

    private suspend fun <T> withAuthenticatedClient(operation: suspend (SpotifyClient) -> T): T {
        val active = authenticatedClient()
        return try {
            operation(active)
        } catch (error: CancellationException) {
            throw error
        } catch (error: SpotifySessionExpiredException) {
            invalidateExpiredSession(active)
            throw error
        }
    }

    private suspend fun invalidateExpiredSession(active: SpotifyClient) {
        val expired =
            mutex.withLock {
                if (client === active) {
                    generation++
                    client = null
                    saveStoredSession("")
                    _authenticated.value = false
                    active
                } else {
                    null
                }
            }
        expired?.close()
    }

    private suspend fun persistSession(active: SpotifyClient) {
        mutex.withLock {
            if (!closed && client === active) {
                saveStoredSession(sessionJson.encodeToString(active.session))
            }
        }
    }

    private suspend fun clearStoredSessionIfCurrent(generation: Long) {
        mutex.withLock {
            if (!closed && generation == this.generation && client == null) {
                saveStoredSession("")
                _authenticated.value = false
            }
        }
    }

    data class SpotifyLoadedPlaylists(
        val playlists: List<SpotifyLoadedPlaylist>,
        val failedCount: Int,
        val failures: List<SpotifyPlaylistFailure> = emptyList(),
    )

    data class SpotifyPlaylistFailure(
        val playlistName: String,
        val reason: String,
    )

    companion object {
        private val sessionJson = Json { ignoreUnknownKeys = true }
        const val MAX_IMPORT_TRACKS = 100_000
        const val MAX_PLAYLIST_TRACKS = 100_000

        internal fun tracksForImport(tracks: List<SpotifyTrackItem>): List<SpotifyImportTrack> =
            tracks
                .filter { track ->
                    track.type.equals("Track", ignoreCase = true) &&
                        !track.isLocal &&
                        !track.uri.startsWith("spotify:local:")
                }
                .mapNotNull { track ->
                    track.name.trim().takeIf(String::isNotBlank)?.let { title ->
                        SpotifyImportTrack(
                            title = title,
                            artist = track.artists.joinToString(", ").trim(),
                            album = track.album.orEmpty(),
                            durationSeconds = track.durationMs?.div(1000),
                        )
                    }
                }

        internal fun playlistsForImport(playlists: List<SpotifyPlaylistMeta>): List<SpotifyPlaylistMeta> =
            playlists.distinctBy(SpotifyPlaylistMeta::uri)
    }
}
