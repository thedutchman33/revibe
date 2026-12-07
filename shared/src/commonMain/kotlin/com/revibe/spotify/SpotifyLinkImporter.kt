package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Imports a public Spotify playlist or album link without a Spotify account.
 * The embed page supplies the first 100 tracks; longer playlists continue
 * through Pathfinder using the anonymous token embedded in that page.
 *
 * Ported from Metrolist's `SpotifyUrlPlaylistImporter` (GPL-3.0).
 */
class SpotifyLinkImporter(private val http: HttpClient) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val tokenMutex = Mutex()
    private var cachedClientToken: String? = null
    private var clientTokenExpiresAtMs: Long = 0L

    fun canHandle(url: String): Boolean {
        val lower = url.lowercase().trim()
        return lower.contains("spotify.com") ||
            lower.startsWith("spotify:playlist:") ||
            lower.startsWith("spotify:album:") ||
            lower.matches(Regex("[a-zA-Z0-9]{22}"))
    }

    /** Strict check used for the paste warning: only playlist/album links and URIs. */
    fun isPlaylistOrAlbumLink(urlOrUri: String): Boolean = parseUrl(urlOrUri) != null

    suspend fun loadPlaylist(
        urlOrUri: String,
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): SpotifyLoadedPlaylist {
        val (type, id) = parseUrl(urlOrUri)
            ?: throw IllegalArgumentException("Enter a valid Spotify playlist or album link.")
        return loadFromEmbed(type, id, onProgress)
    }

    private fun parseUrl(input: String): Pair<String, String>? {
        val trimmed = input.trim()
        Regex("""spotify\.com/(?:[a-zA-Z0-9_-]+/)?playlist/([a-zA-Z0-9]+)""")
            .find(trimmed)
            ?.let { return "playlist" to it.groupValues[1] }
        Regex("""spotify\.com/(?:[a-zA-Z0-9_-]+/)?album/([a-zA-Z0-9]+)""")
            .find(trimmed)
            ?.let { return "album" to it.groupValues[1] }
        Regex("""spotify:(playlist|album):([a-zA-Z0-9]+)""")
            .find(trimmed)
            ?.let { return it.groupValues[1] to it.groupValues[2] }
        if (trimmed.matches(Regex("^[a-zA-Z0-9]{22}$"))) return "playlist" to trimmed
        return null
    }

    private suspend fun loadFromEmbed(
        type: String,
        id: String,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): SpotifyLoadedPlaylist {
        val embed = readEmbed(type, id)
        val title = embed.title
        val coverUrl = embed.coverUrl
        val trackList = embed.trackList
        val tracks = mutableListOf<SpotifyImportTrack>()

        for (item in trackList) {
            val trackObj = item.jsonObject
            val trackTitle =
                trackObj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
                    ?: continue
            val artist =
                trackObj["subtitle"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    .replace('\u00A0', ' ')
            tracks += SpotifyImportTrack(trackTitle, artist)
        }

        if (type == "playlist" && trackList.size >= 100) {
            val accessToken = embed.accessToken
            if (accessToken.isNullOrBlank()) {
                throw SpotifyException("Spotify did not return a pagination token for this playlist.")
            }
            paginatePlaylistTracks(id, accessToken, trackList.size, tracks, onProgress, title, coverUrl)
        } else {
            onProgress(tracks.size, tracks.size)
        }

        if (tracks.isEmpty()) throw SpotifyException("No playable tracks were found in this Spotify $type.")
        return SpotifyLoadedPlaylist(
            uri = "spotify:$type:$id",
            name = title,
            image = coverUrl,
            tracks = tracks,
            reachedTrackLimit = tracks.size >= MAX_TRACKS,
        )
    }

    /**
     * Reads only the embed page, enough to show a playlist's name and size
     * before any tracks are matched or imported.
     */
    suspend fun inspect(urlOrUri: String): SpotifyLinkInfo? {
        val (type, id) = parseUrl(urlOrUri) ?: return null
        val embed = readEmbed(type, id)
        val complete = type != "playlist" || embed.trackList.size < 100
        return SpotifyLinkInfo(
            uri = "spotify:$type:$id",
            name = embed.title,
            coverUrl = embed.coverUrl,
            trackCount = embed.trackList.size.takeIf { complete && it > 0 },
        )
    }

    private data class EmbedPage(
        val title: String,
        val coverUrl: String?,
        val trackList: JsonArray,
        val accessToken: String?,
    )

    private suspend fun readEmbed(type: String, id: String): EmbedPage {
        val embedUrl = "https://open.spotify.com/embed/$type/$id"
        val response =
            http.get(embedUrl) {
                header(HttpHeaders.UserAgent, USER_AGENT)
                header(HttpHeaders.Accept, "text/html")
            }
        val html = response.bodyAsText()
        if (response.status.value >= 400 || html.isBlank()) {
            throw SpotifyException("Spotify $type not found (HTTP ${response.status.value})")
        }
        val script =
            Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
                .find(html)
                ?.groupValues
                ?.get(1)
                ?: throw SpotifyException("Could not parse the Spotify embed payload.")
        val root = json.parseToJsonElement(script).jsonObject
        val pageProps = root["props"]?.jsonObject?.get("pageProps")?.jsonObject
        val state = pageProps?.get("state")?.jsonObject
        val entity = state?.get("data")?.jsonObject?.get("entity")?.jsonObject
            ?: throw SpotifyException("Spotify metadata was not present in the embed page.")

        val title =
            entity["name"]?.jsonPrimitive?.contentOrNull
                ?: entity["title"]?.jsonPrimitive?.contentOrNull
                ?: if (type == "playlist") "Spotify playlist" else "Spotify album"
        val coverUrl =
            entity["coverArt"]
                ?.jsonObject
                ?.get("sources")
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonObject
                ?.get("url")
                ?.jsonPrimitive
                ?.contentOrNull
                ?: entity["visualIdentity"]
                    ?.jsonObject
                    ?.get("image")
                    ?.jsonArray
                    ?.lastOrNull()
                    ?.jsonObject
                    ?.get("url")
                    ?.jsonPrimitive
                    ?.contentOrNull
        val trackList = entity["trackList"]?.jsonArray ?: JsonArray(emptyList())
        val accessToken =
            state
                ?.get("settings")
                ?.jsonObject
                ?.get("session")
                ?.jsonObject
                ?.get("accessToken")
                ?.jsonPrimitive
                ?.contentOrNull
        return EmbedPage(title, coverUrl, trackList, accessToken)
    }

    private suspend fun paginatePlaylistTracks(
        playlistId: String,
        accessToken: String,
        initialOffset: Int,
        tracks: MutableList<SpotifyImportTrack>,
        onProgress: (loaded: Int, total: Int?) -> Unit,
        title: String,
        coverUrl: String?,
    ): SpotifyLoadedPlaylist {
        val clientToken = clientToken()
            ?: throw SpotifyException("Spotify did not issue a pagination client token.")
        var offset = initialOffset
        var rateLimitRetries = 0
        var totalCount = tracks.size

        while (tracks.size < MAX_TRACKS) {
            val requestBody =
                buildJsonObject {
                    put("operationName", "fetchPlaylistContents")
                    put(
                        "variables",
                        buildJsonObject {
                            put("uri", "spotify:playlist:$playlistId")
                            put("offset", offset)
                            put("limit", 50)
                            put("includeEpisodeContentRatingsV2", true)
                        },
                    )
                    put(
                        "extensions",
                        buildJsonObject {
                            put(
                                "persistedQuery",
                                buildJsonObject {
                                    put("version", 1)
                                    put("sha256Hash", SpotifyQueries.PLAYLIST_CONTENTS_HASH)
                                },
                            )
                        },
                    )
                }
            val response =
                try {
                    http.post(SpotifyQueries.PATHFINDER_URL) {
                        header(HttpHeaders.Authorization, "Bearer $accessToken")
                        header("client-token", clientToken)
                        header(HttpHeaders.Accept, "application/json")
                        header(HttpHeaders.Origin, "https://open.spotify.com")
                        header(HttpHeaders.Referrer, "https://open.spotify.com/")
                        header("app-platform", "WebPlayer")
                        header("spotify-app-version", APP_VERSION)
                        header(HttpHeaders.UserAgent, USER_AGENT)
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(JsonObject.serializer(), requestBody))
                    }
                } catch (error: Exception) {
                    throw SpotifyException("Spotify pagination failed.", error)
                }

            if (response.status.value == 429) {
                val retryAfter = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull() ?: 2L
                if (retryAfter in 1..5 && rateLimitRetries++ < 2) {
                    delay((retryAfter * 1000L).milliseconds)
                    continue
                }
                throw SpotifyException("Spotify is rate limiting this playlist. Try again shortly.")
            }
            rateLimitRetries = 0
            if (response.status.value >= 400) {
                throw SpotifyException("Spotify pagination failed (HTTP ${response.status.value}).")
            }

            val root = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val content = root["data"]?.jsonObject?.get("playlistV2")?.jsonObject?.get("content")?.jsonObject
                ?: throw SpotifyException("Spotify returned an incomplete playlist page.")
            val items = content["items"]?.jsonArray
                ?: throw SpotifyException("Spotify returned an incomplete playlist page.")
            totalCount = content["totalCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                ?: throw SpotifyException("Spotify returned an incomplete playlist page.")
            if (offset >= totalCount) break
            if (items.isEmpty()) throw SpotifyException("Spotify returned an empty playlist page.")

            for (item in items) {
                val entry = item as? JsonObject ?: continue
                val wrapper = (entry["itemV2"] as? JsonObject) ?: (entry["track"] as? JsonObject) ?: entry
                val track = wrapper["data"] as? JsonObject ?: wrapper
                val trackTitle = (track["name"] as? kotlinx.serialization.json.JsonPrimitive)
                    ?.contentOrNull?.trim().orEmpty()
                val uri =
                    (track["uri"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                        ?: (wrapper["_uri"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                        ?: (wrapper["uri"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
                if (uri.startsWith("spotify:local:") || trackTitle.isBlank()) continue
                val artist =
                    ((track["artists"] as? JsonObject)?.get("items") as? JsonArray)
                        .orEmpty()
                        .mapNotNull { artistItem ->
                            val profile = (artistItem as? JsonObject)?.get("profile") as? JsonObject
                            (profile?.get("name") as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                        }
                        .joinToString(", ")
                        .replace('\u00A0', ' ')
                tracks += SpotifyImportTrack(trackTitle, artist)
                if (tracks.size >= MAX_TRACKS) break
            }
            onProgress(tracks.size, totalCount)
            offset += items.size
            if (offset >= totalCount) break
        }
        return SpotifyLoadedPlaylist(
            uri = "spotify:playlist:$playlistId",
            name = title,
            image = coverUrl,
            tracks = tracks,
            reachedTrackLimit = tracks.size >= MAX_TRACKS,
        )
    }

    private suspend fun clientToken(): String? =
        tokenMutex.withLock {
            val now = System.currentTimeMillis()
            if (cachedClientToken != null && now < clientTokenExpiresAtMs) return cachedClientToken
            val payload =
                buildJsonObject {
                    put(
                        "client_data",
                        buildJsonObject {
                            put("client_version", APP_VERSION)
                            put("client_id", WEB_CLIENT_ID)
                            put(
                                "js_sdk_data",
                                buildJsonObject {
                                    put("device_brand", "unknown")
                                    put("device_model", "unknown")
                                    put("os", "android")
                                    put("os_version", "unknown")
                                    put("device_id", randomDeviceId())
                                    put("device_type", "computer")
                                },
                            )
                        },
                    )
                }
            val response =
                try {
                    http.post("https://clienttoken.spotify.com/v1/clienttoken") {
                        header(HttpHeaders.UserAgent, USER_AGENT)
                        header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                        header(HttpHeaders.Origin, "https://open.spotify.com")
                        header(HttpHeaders.Referrer, "https://open.spotify.com/")
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(JsonObject.serializer(), payload))
                    }
                } catch (_: Exception) {
                    return null
                }
            if (response.status.value >= 400) return null
            val granted =
                runCatching {
                    json.parseToJsonElement(response.bodyAsText()).jsonObject["granted_token"]?.jsonObject
                }.getOrNull() ?: return null
            val token = granted["token"]?.jsonPrimitive?.contentOrNull ?: return null
            val expiresAfter = granted["expires_after_seconds"]?.jsonPrimitive?.contentOrNull
                ?.toLongOrNull() ?: 1_209_600L
            cachedClientToken = token
            clientTokenExpiresAtMs = now + (expiresAfter * 1000L) - 60_000L
            token
        }

    private fun randomDeviceId(): String =
        (1..32).map { "0123456789abcdef"[kotlin.random.Random.nextInt(16)] }.joinToString("")

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        const val WEB_CLIENT_ID = "d8a5ed958d274c2e8ee717e6a4b0971d"
        const val APP_VERSION = "1.2.96.390.gd46a85db"
        const val MAX_TRACKS = 100_000
    }
}
