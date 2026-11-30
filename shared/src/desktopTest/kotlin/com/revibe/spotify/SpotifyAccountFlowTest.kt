package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifyAccountFlowTest {
    private val config = SpotifyConfig(engineFactory = CIO)

    @Test
    fun `signs in exchanges tokens and loads library playlists and tracks`() = runBlocking {
        var tokenRequests = 0
        var clientTokenRequests = 0
        val pathfinderOperations = mutableListOf<String>()
        val http =
            http { request ->
                when (request.url.encodedPath) {
                    "/api/token" -> {
                        tokenRequests++
                        val totp = request.url.parameters["totp"]
                        assertTrue(totp != null && Regex("""\d{6}""").matches(totp))
                        assertEquals(totp, request.url.parameters["totpServer"])
                        assertEquals("61", request.url.parameters["totpVer"])
                        assertEquals("sp_dc=test-sp-dc", request.headers[HttpHeaders.Cookie])
                        respondJson(
                            tokenJson(),
                            cookies = listOf("sp_t=device-token; Path=/; Secure; HttpOnly"),
                        )
                    }

                    "/v1/clienttoken" -> {
                        clientTokenRequests++
                        assertNull(request.headers[HttpHeaders.Origin])
                        val deviceId =
                            Json
                                .parseToJsonElement(request.body.toByteArray().decodeToString())
                                .jsonObject["client_data"]!!
                                .jsonObject["js_sdk_data"]!!
                                .jsonObject["device_id"]!!
                                .jsonPrimitive
                                .content
                        assertEquals("device-token", deviceId)
                        respondJson("""{"granted_token":{"token":"client-token","expires_after_seconds":1209600}}""")
                    }

                    "/pathfinder/v2/query" -> {
                        assertEquals("Bearer access-token", request.headers[HttpHeaders.Authorization])
                        assertEquals("client-token", request.headers["client-token"])
                        assertEquals("WebPlayer", request.headers["app-platform"])
                        val operation =
                            Json
                                .parseToJsonElement(request.body.toByteArray().decodeToString())
                                .jsonObject["operationName"]!!
                                .jsonPrimitive
                                .content
                        pathfinderOperations += operation
                        when (operation) {
                            "libraryV3" -> respondJson(libraryPage())
                            "fetchPlaylist" -> respondJson(playlistTracksPage())
                            "fetchLibraryTracks" -> respondJson(likedSongsPage())
                            else -> error("Unexpected operation $operation")
                        }
                    }

                    else -> error("Unexpected request ${request.url}")
                }
            }
        val client = SpotifyClient(config, http, SpotifyAuth(http, config))

        val session = client.loginWithSession("test-sp-dc")

        assertEquals("test-sp-dc", session.spDc)
        assertEquals("device-token", session.spT)
        assertEquals("access-token", session.accessToken)
        assertEquals("client-token", session.clientToken)
        assertEquals(1, tokenRequests)
        assertEquals(1, clientTokenRequests)

        val playlists = client.listPlaylists()
        assertEquals(2, playlists.size)
        assertEquals("Liked Songs", playlists.first().name)
        assertEquals(SpotifyPlaylistSource.LIKED_SONGS, playlists.first().source)
        assertEquals("Road Trip", playlists.last().name)
        assertEquals("Aman", playlists.last().owner)
        assertEquals("https://img.test/cover", playlists.last().image)

        val tracks = client.playlistTracks("spotify:playlist:abc")
        assertEquals(2, tracks.size)
        assertEquals("Kesariya", tracks.first().name)
        assertEquals(listOf("Arijit Singh"), tracks.first().artists)
        assertEquals("Brahmastra", tracks.first().album)
        assertEquals(268_000L, tracks.first().durationMs)

        val liked = client.likedSongs()
        assertEquals(listOf("Liked One", "Liked Two"), liked.map { it.name })
        assertTrue(pathfinderOperations.containsAll(listOf("libraryV3", "fetchPlaylist", "fetchLibraryTracks")))
    }

    @Test
    fun `browser harvest skips api token and uses its live client metadata`() = runBlocking {
        var tokenRequests = 0
        var clientTokenRequests = 0
        val http =
            http { request ->
                when (request.url.encodedPath) {
                    "/api/token" -> {
                        tokenRequests++
                        error("the browser-harvested token must not be replaced by a forged one")
                    }

                    "/v1/clienttoken" -> {
                        clientTokenRequests++
                        val clientData =
                            Json
                                .parseToJsonElement(request.body.toByteArray().decodeToString())
                                .jsonObject["client_data"]!!
                                .jsonObject
                        assertEquals("live-version", clientData["client_version"]!!.jsonPrimitive.content)
                        assertEquals("live-client", clientData["client_id"]!!.jsonPrimitive.content)
                        val deviceId =
                            clientData["js_sdk_data"]!!
                                .jsonObject["device_id"]!!
                                .jsonPrimitive
                                .content
                        assertEquals("device-123", deviceId)
                        respondJson("""{"granted_token":{"token":"client-token"}}""")
                    }

                    "/pathfinder/v2/query" -> {
                        assertEquals("Bearer harvested-token", request.headers[HttpHeaders.Authorization])
                        assertEquals("client-token", request.headers["client-token"])
                        respondJson(libraryPage())
                    }

                    else -> error("Unexpected request ${request.url}")
                }
            }
        val client = SpotifyClient(config, http, SpotifyAuth(http, config))

        val session =
            client.loginWithBrowserSession(
                SpotifyBrowserSession(
                    spDc = "test-sp-dc",
                    spT = "device-123",
                    accessToken = "harvested-token",
                    accessTokenExpiresAtMs = System.currentTimeMillis() + 3_600_000,
                    clientId = "live-client",
                    clientVersion = "live-version",
                ),
            )

        assertEquals("harvested-token", session.accessToken)
        assertEquals("device-123", session.spT)
        assertEquals("client-token", session.clientToken)
        assertEquals(0, tokenRequests)
        assertEquals(1, clientTokenRequests)
        assertEquals(2, client.listPlaylists().size)
    }

    @Test
    fun `manager persists restores and clears the signed in session`() = runBlocking {
        var stored: String? = null
        val http = accountHttp()
        fun manager() =
            SpotifyImportManager(
                clientFactory = { SpotifyClient(config, http, SpotifyAuth(http, config)) },
                loadStoredSession = { stored },
                saveStoredSession = { stored = it },
            )
        val first = manager()

        first.authenticate("test-sp-dc")

        assertTrue(first.authenticated.value)
        assertTrue(stored.orEmpty().contains("test-sp-dc"))
        assertTrue(stored.orEmpty().contains("device-token"))
        assertTrue(stored.orEmpty().contains("access-token"))
        assertEquals(2, first.loadPlaylists().size)

        val persisted = stored ?: error("session was not saved")
        val second = manager()
        assertTrue(second.restorePersistedSession(), "stored session restores without a new login")
        assertTrue(second.authenticated.value)
        assertEquals("Road Trip", second.loadPlaylists().last().name)

        second.logout()
        assertFalse(second.authenticated.value)
        assertEquals("", stored)
    }

    @Test
    fun `rejected session cookie surfaces as expired and is not persisted`() = runBlocking {
        var stored: String? = null
        val http =
            http { request ->
                when (request.url.encodedPath) {
                    "/api/token" -> respond("expired", HttpStatusCode.Unauthorized)
                    else -> error("Unexpected request ${request.url}")
                }
            }
        val manager =
            SpotifyImportManager(
                clientFactory = { SpotifyClient(config, http, SpotifyAuth(http, config)) },
                loadStoredSession = { stored },
                saveStoredSession = { stored = it },
            )

        val error = runCatching { manager.authenticate("bad-sp-dc") }.exceptionOrNull()

        assertTrue(error is SpotifySessionExpiredException, "expected session expired, got $error")
        assertFalse(manager.authenticated.value)
        assertNull(stored)
    }

    private fun http(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): HttpClient =
        HttpClient(MockEngine { request -> handler(request) }) {
            expectSuccess = false
            followRedirects = false
        }

    private fun accountHttp(): HttpClient =
        http { request ->
            when (request.url.encodedPath) {
                "/api/token" ->
                    respondJson(
                        tokenJson(),
                        cookies = listOf("sp_t=device-token; Path=/; Secure; HttpOnly"),
                    )
                "/v1/clienttoken" -> respondJson("""{"granted_token":{"token":"client-token"}}""")
                "/pathfinder/v2/query" -> {
                    val operation =
                        Json
                            .parseToJsonElement(request.body.toByteArray().decodeToString())
                            .jsonObject["operationName"]!!
                            .jsonPrimitive
                            .content
                    when (operation) {
                        "libraryV3" -> respondJson(libraryPage())
                        else -> error("Unexpected operation $operation")
                    }
                }

                else -> error("Unexpected request ${request.url}")
            }
        }

    @Test
    fun `policy denied session is reported with spotifys reason`() = runBlocking {
        val http =
            http { request ->
                when (request.url.encodedPath) {
                    "/api/token" ->
                        respondJson(
                            """{"isAnonymous":false,"_notes":"Usage of this endpoint is not permitted under the Spotify Developer Terms"}""",
                        )
                    else -> error("Unexpected request ${request.url}")
                }
            }

        val error = runCatching { SpotifyAuth(http, config).fetchAccessToken("test-sp-dc") }.exceptionOrNull()

        assertTrue(error is SpotifyAuthException, "expected an auth error, got $error")
        assertTrue(error.message.orEmpty().contains("not permitted"), "unexpected message: ${error.message}")
    }

    @Test
    fun `helper payload keeps the harvested web-player session`() {
        val payload =
            """{"spotifyCookie":"cookie","spotifyDeviceId":"device","accessToken":"token","accessTokenExpiresAtMs":1234,"clientId":"client","clientVersion":"version"}"""

        val session = spotifyBrowserSessionFromHelperPayload(payload)

        assertEquals("cookie", session?.spDc)
        assertEquals("device", session?.spT)
        assertEquals("token", session?.accessToken)
        assertEquals(1234L, session?.accessTokenExpiresAtMs)
        assertEquals("client", session?.clientId)
        assertEquals("version", session?.clientVersion)
        assertNull(spotifyBrowserSessionFromHelperPayload("""{"spotifyCookie":"cookie"}"""))
        assertNull(spotifyBrowserSessionFromHelperPayload("not json"))
    }

    @Test
    fun `set cookie parser reads only the named cookie`() {
        val headers =
            listOf(
                "sp_t=device-token; Path=/; Secure; HttpOnly",
                "sp_dc=session-cookie; Path=/; Domain=.spotify.com",
            )

        assertEquals("device-token", spotifySetCookie(headers, "sp_t"))
        assertEquals("session-cookie", spotifySetCookie(headers, "sp_dc"))
        assertNull(spotifySetCookie(headers, "missing"))
        assertNull(spotifySetCookie(null, "sp_t"))
    }

    private fun tokenJson(): String =
        """{"accessToken":"access-token","accessTokenExpirationTimestampMs":${System.currentTimeMillis() + 3_600_000},"isAnonymous":false}"""

    private fun MockRequestHandleScope.respondJson(
        json: String,
        cookies: List<String> = emptyList(),
    ) = respond(
        content = json,
        status = HttpStatusCode.OK,
        headers =
            Headers.build {
                append(HttpHeaders.ContentType, "application/json")
                cookies.forEach { append(HttpHeaders.SetCookie, it) }
            },
    )

    private fun libraryPage(): String =
        """
        {"data":{"me":{"libraryV3":{"totalCount":2,"items":[
          {"item":{"__typename":"PlaylistResponseWrapper","data":{
            "uri":"spotify:playlist:abc","name":"Road Trip",
            "ownerV2":{"data":{"name":"Aman"}},"description":"Songs",
            "images":{"items":[{"sources":[{"url":"https://img.test/cover"}]}]}
          }}},
          {"item":{"__typename":"LibraryPseudoPlaylistResponseWrapper","data":{
            "uri":"spotify:collection:tracks","name":"Liked Songs","count":"2"
          }}}
        ]}}}}
        """.trimIndent()

    private fun playlistTracksPage(): String =
        """
        {"data":{"playlistV2":{"content":{"totalCount":2,"items":[
          {"itemV2":{"data":{"uri":"spotify:track:one","name":"Kesariya","__typename":"Track",
            "artists":{"items":[{"profile":{"name":"Arijit Singh"}}]},
            "albumOfTrack":{"name":"Brahmastra"},
            "duration":{"totalMilliseconds":268000}}}},
          {"itemV2":{"data":{"uri":"spotify:track:two","name":"Blinding Lights","__typename":"Track",
            "artists":{"items":[{"profile":{"name":"The Weeknd"}}]},
            "duration":{"totalMilliseconds":200000}}}}
        ]}}}}
        """.trimIndent()

    private fun likedSongsPage(): String =
        """
        {"data":{"me":{"library":{"tracks":{"totalCount":2,"items":[
          {"track":{"data":{"uri":"spotify:track:liked1","name":"Liked One","isPlayable":true,
            "trackDuration":{"totalMilliseconds":180000}}}},
          {"track":{"data":{"uri":"spotify:track:liked2","name":"Liked Two","isPlayable":true,
            "trackDuration":{"totalMilliseconds":190000}}}}
        ]}}}}}
        """.trimIndent()
}
