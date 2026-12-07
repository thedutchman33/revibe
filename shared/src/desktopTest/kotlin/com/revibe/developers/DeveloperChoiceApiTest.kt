package com.revibe.developers

import com.revibe.account.AccountUser
import com.revibe.account.CloudConfig
import com.revibe.account.StoredSession
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeveloperChoiceApiTest {

    private val config = CloudConfig("https://example.supabase.co", "anon-key")

    private val session = StoredSession(
        accessToken = "access-1",
        refreshToken = "refresh-1",
        expiresAt = 9_999_999_999_999L,
        user = AccountUser(id = "admin-1", email = "admin@example.com", role = "admin"),
    )

    private fun api(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): DeveloperChoiceApi {
        val client = HttpClient(MockEngine { request -> handler(request) }) {
            expectSuccess = false
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false })
            }
        }
        return DeveloperChoiceApi(client, config)
    }

    private val publicJson = """
        [
          {
            "id": "pub-1",
            "playlist_id": "playlist-1",
            "title": "Late night picks",
            "description": "Curated by the developer",
            "artwork_url": null,
            "sort_order": 1,
            "published": true,
            "published_at": "2026-12-04T10:00:00Z",
            "dev_choice_tracks": [
              {
                "entry_id": "entry-2",
                "track_id": "track-2",
                "position": 2,
                "track": {
                  "id": "track-2", "title": "Second", "artist": "Artist",
                  "album": "Album", "durationMs": 200000,
                  "artworkUrl": "https://example.com/second.jpg",
                  "source": "YOUTUBE_MUSIC"
                }
              },
              {
                "entry_id": "entry-1",
                "track_id": "track-1",
                "position": 1,
                "track": {
                  "id": "track-1", "title": "First", "artist": "Artist",
                  "album": "Album", "durationMs": 180000,
                  "artworkUrl": "https://example.com/first.jpg",
                  "source": "YOUTUBE_MUSIC"
                }
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun `public shelf is anonymous and parses ordered playable tracks`() = runBlocking {
        var authorization: String? = null
        var apiKey: String? = null
        var select: String? = null
        val api = api { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            apiKey = request.headers["apikey"]
            select = request.url.parameters["select"]
            respond(
                content = publicJson,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        val shelf = api.loadPublished()

        assertNull(authorization, "guest reads must not send a bearer token")
        assertEquals("anon-key", apiKey)
        assertTrue(select!!.contains("dev_choice_tracks"))
        val playlist = shelf.single()
        assertEquals("playlist-1", playlist.playlistId)
        assertEquals(listOf("track-1", "track-2"), playlist.tracks.map { it.id })
        assertEquals(2, playlist.trackCount)
        assertEquals("https://example.com/first.jpg", playlist.artwork)
        assertNull(playlist.tracks.first().streamUrl)
    }

    @Test
    fun `admin publish sends the session and returns the publication id`() = runBlocking {
        var authorization: String? = null
        var body = ""
        val api = api { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            body = request.body.toByteArray().decodeToString()
            respond(
                content = "\"pub-42\"",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        val id = api.publish(
            session = session,
            playlistId = "playlist-1",
            title = "Public title",
            description = "Public description",
            artworkUrl = "https://example.com/cover.jpg",
        )

        assertEquals("Bearer access-1", authorization)
        assertEquals("pub-42", id)
        assertTrue(body.contains("\"p_playlist_id\":\"playlist-1\""))
        assertTrue(body.contains("\"p_artwork_url\":\"https://example.com/cover.jpg\""))
    }

    @Test
    fun `admin denial surfaces the backend message and status`() = runBlocking {
        val api = api {
            respondError(
                status = HttpStatusCode.Forbidden,
                content = """{"message":"Administrator access required.","code":"42501"}""",
            )
        }

        val error = assertFailsWith<DeveloperChoiceException> {
            api.publish(session, "playlist-1", "Title", "Description", null)
        }

        assertEquals(403, error.statusCode)
        assertTrue(error.isUnauthorized)
        assertEquals("Administrator access required.", error.message)
    }

    @Test
    fun `published shelf is cached for thirty seconds and force refreshes`() = runBlocking {
        var calls = 0
        var fail = false
        var now = 1_000_000L
        val api = api {
            calls++
            if (fail) {
                respondError(HttpStatusCode.ServiceUnavailable, "{\"message\":\"offline\"}")
            } else {
                respond(
                    content = publicJson,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val repository = DeveloperChoiceRepository(api, config, now = { now })

        assertEquals(1, repository.refresh().size)
        assertEquals(1, repository.refresh().size)
        assertEquals(1, calls, "a second Home entry inside the TTL should reuse the cache")

        now += 30_001
        assertEquals(1, repository.refresh().size)
        assertEquals(2, calls, "the shelf should reload after the TTL")

        fail = true
        assertEquals(1, repository.refresh(force = true).size, "a failed refresh keeps the last good shelf")
        assertEquals(3, calls)
    }
}
