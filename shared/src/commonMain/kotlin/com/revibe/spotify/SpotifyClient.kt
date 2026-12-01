package com.revibe.spotify

import com.revibe.platform.currentTimeMillis
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HeaderValueParam
import io.ktor.http.content.TextContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

private const val PAGE_SIZE = 50
private const val PLAYLIST_PAGE_SIZE = 100

/**
 * Spotify web-player GraphQL client. Ported from Metrolist's
 * `meow.nyx.spotlib.SpotifyClient` (GPL-3.0) and trimmed to playlist import.
 * The current Pathfinder hashes and web-player token flow are adapted from
 * BitChord v1.9.2 (GPL-3.0).
 */
class SpotifyClient internal constructor(
    private val config: SpotifyConfig,
    private val http: HttpClient,
    private val auth: SpotifyAuth,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val authMutex = Mutex()
    private var currentSession = SpotifySession()

    companion object {
        fun create(config: SpotifyConfig): SpotifyClient {
            val http = createSpotifyHttp(config)
            return SpotifyClient(config, http, SpotifyAuth(http, config))
        }
    }

    val session: SpotifySession get() = currentSession

    fun attachSession(session: SpotifySession): SpotifyClient {
        currentSession = session
        return this
    }

    suspend fun loginWithSession(spDc: String): SpotifySession {
        attachSession(SpotifySession(spDc = spDc))
        ensureAuth()
        return currentSession
    }

    /** Uses the token the real web player minted instead of signing `/api/token` ourselves. */
    suspend fun loginWithBrowserSession(browser: SpotifyBrowserSession): SpotifySession {
        attachSession(browser.toSpotifySession())
        ensureAuth()
        return currentSession
    }

    suspend fun ensureAuth() {
        authMutex.withLock {
            if (!currentSession.hasLoginCookie) {
                throw SpotifyAuthException("Sign in to Spotify first")
            }
            if (!currentSession.accessTokenValid) {
                // A harvested token can only be replaced by the web player, so
                // ask for a fresh sign-in instead of falling back to forging one.
                if (currentSession.clientVersion.isNotBlank()) {
                    throw SpotifySessionExpiredException("Spotify session expired. Sign in again.")
                }
                val token = auth.fetchAccessToken(currentSession.spDc)
                currentSession =
                    currentSession.copy(
                        spDc = auth.refreshedSessionCookie ?: currentSession.spDc,
                        spT = auth.refreshedDeviceId ?: currentSession.spT,
                        accessToken = token.accessToken,
                        accessTokenExpiresAtMs = token.accessTokenExpirationTimestampMs,
                    )
            }
            if (!currentSession.clientTokenValid) {
                currentSession =
                    currentSession.copy(
                        clientToken =
                            auth.fetchClientToken(
                                deviceId = currentSession.spT,
                                clientVersion = currentSession.clientVersion,
                                clientId = currentSession.clientId,
                            ),
                        clientTokenFetchedAtMs = currentTimeMillis(),
                    )
            }
        }
    }

    suspend fun query(
        operation: String,
        hash: String,
        variables: JsonObject,
        maxResponseBytes: Int = 2 * 1024 * 1024,
        rateLimitRetries: Int = 2,
    ): JsonObject {
        val body =
            buildJsonObject {
                put("variables", variables)
                put("operationName", operation)
                put(
                    "extensions",
                    buildJsonObject {
                        put(
                            "persistedQuery",
                            buildJsonObject {
                                put("version", 1)
                                put("sha256Hash", hash)
                            },
                        )
                    },
                )
            }

        suspend fun postQuery(): io.ktor.client.statement.HttpResponse {
            ensureAuth()
            val accessToken = currentSession.accessToken
                ?: throw SpotifyAuthException("not logged in (no access token)")
            val clientToken = currentSession.clientToken
                ?: throw SpotifyAuthException("not logged in (no client token)")
            return http.post(SpotifyQueries.PATHFINDER_URL) {
                headers {
                    append(HttpHeaders.Accept, "application/json")
                    append(HttpHeaders.Origin, "https://open.spotify.com")
                    append(HttpHeaders.Referrer, "https://open.spotify.com/")
                    append("app-platform", "WebPlayer")
                    append(HttpHeaders.Authorization, "Bearer $accessToken")
                    append("client-token", clientToken)
                }
                setBody(
                    TextContent(
                        json.encodeToString(JsonObject.serializer(), body),
                        ContentType(
                            "application",
                            "json",
                            listOf(HeaderValueParam("charset", "UTF-8")),
                        ),
                    ),
                )
            }
        }

        var retries = 0
        var response = postQuery()
        while (response.status.value == 429 && retries++ < rateLimitRetries) {
            val retryAfterSeconds =
                response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()?.takeIf { it >= 0 } ?: 2L
            delay(retryAfterSeconds.seconds)
            response = postQuery()
        }
        if (response.status.value == 429) {
            throw SpotifyException("$operation: Spotify rate limited")
        }
        if (response.status.value == 401) {
            throw SpotifySessionExpiredException("$operation: Spotify session expired")
        }
        if (response.status.value >= 400) {
            throw SpotifyException("$operation: HTTP ${response.status.value}")
        }
        val raw = response.bodyAsText()
        if (raw.length > maxResponseBytes) throw SpotifyException("$operation: response too large")
        val data = json.parseToJsonElement(raw).jsonObject
        if (data["errors"] != null) throw SpotifyException("$operation: Spotify returned GraphQL errors")
        return data
    }

    suspend fun listPlaylists(includeLikedSongs: Boolean = true): List<SpotifyPlaylistMeta> {
        val result = ArrayList<SpotifyPlaylistMeta>()
        var likedSongs: SpotifyPlaylistMeta? = null
        var offset = 0
        while (true) {
            val parsed =
                parseSpotifyLibraryPage(
                    query(
                        "libraryV3",
                        SpotifyQueries.LIBRARY_V3_HASH,
                        libraryV3Variables(offset, PAGE_SIZE),
                    ),
                    emptyList(),
                )
            result.addAll(parsed.playlists)
            if (parsed.likedSongs != null) likedSongs = parsed.likedSongs
            offset += PAGE_SIZE
            if (parsed.totalCount <= 0 || offset >= parsed.totalCount) break
        }
        if (includeLikedSongs) likedSongs?.let { result.add(0, it) }
        return result
    }

    suspend fun playlistTracks(
        uri: String,
        maxTracks: Int = Int.MAX_VALUE,
        onProgress: ((loaded: Int, total: Int) -> Unit)? = null,
    ): List<SpotifyTrackItem> {
        require(maxTracks >= 0) { "maxTracks must not be negative" }
        if (maxTracks == 0) return emptyList()
        val output = ArrayList<SpotifyTrackItem>()
        var offset = 0
        while (true) {
            val page =
                query(
                    "fetchPlaylist",
                    SpotifyQueries.ACCOUNT_PLAYLIST_HASH,
                    buildJsonObject {
                        put("uri", uri)
                        put("offset", offset)
                        put("limit", PLAYLIST_PAGE_SIZE)
                        put("enableWatchFeedEntrypoint", false)
                    },
                )
            val (items, total) = parseSpotifyPlaylistContentsPage(page)
            output.addAll(items)
            onProgress?.invoke(output.size.coerceAtMost(maxTracks), total)
            offset += PLAYLIST_PAGE_SIZE
            if (items.isEmpty() || total <= 0 || output.size >= total || output.size >= maxTracks) break
        }
        return reindex(output.take(maxTracks))
    }

    suspend fun likedSongs(
        maxTracks: Int = Int.MAX_VALUE,
        onProgress: ((loaded: Int, total: Int) -> Unit)? = null,
    ): List<SpotifyTrackItem> {
        require(maxTracks >= 0) { "maxTracks must not be negative" }
        if (maxTracks == 0) return emptyList()
        val output = ArrayList<SpotifyTrackItem>()
        var offset = 0
        while (true) {
            val page =
                query(
                    "fetchLibraryTracks",
                    SpotifyQueries.LIBRARY_TRACKS_HASH,
                    buildJsonObject {
                        put("offset", offset)
                        put("limit", PAGE_SIZE)
                    },
                )
            val (items, total) = parseSpotifyLikedSongsPage(page)
            output.addAll(items)
            onProgress?.invoke(output.size.coerceAtMost(maxTracks), total)
            offset += PAGE_SIZE
            if (items.isEmpty() || total <= 0 || output.size >= total || output.size >= maxTracks) break
        }
        return reindex(output.take(maxTracks))
    }

    suspend fun profile(): SpotifyAccountProfile =
        parseSpotifyProfile(
            query("profileAttributes", SpotifyQueries.PROFILE_ATTRIBUTES_HASH, buildJsonObject {}),
        )

    fun close() {
        http.close()
    }

    private fun libraryV3Variables(offset: Int, limit: Int): JsonObject =
        buildJsonObject {
            put("filters", buildJsonArray { add("Playlists") })
            put("order", JsonNull)
            put("textFilter", "")
            put("features", buildJsonArray { SpotifyQueries.LIBRARY_FEATURES.forEach(::add) })
            put("limit", limit)
            put("offset", offset)
            put("flatten", true)
            put("expandedFolders", buildJsonArray {})
            put("folderUri", JsonNull)
            put("includeFoldersWhenFlattening", false)
        }

    private fun reindex(tracks: List<SpotifyTrackItem>): List<SpotifyTrackItem> =
        tracks.mapIndexed { index, track -> track.copy(position = index + 1) }
}
