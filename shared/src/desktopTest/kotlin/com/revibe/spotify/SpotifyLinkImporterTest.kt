package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpotifyLinkImporterTest {
    @Test
    fun `public playlist embed imports title cover artists and order`() = runBlocking {
        val requests = mutableListOf<String>()
        val importer = importer { request ->
            requests += request.url.encodedPath
            respondHtml(embedHtml(trackCount = 2))
        }
        val progress = mutableListOf<Pair<Int, Int?>>()

        val playlist =
            importer.loadPlaylist("https://open.spotify.com/playlist/abc") { loaded, total ->
                progress += loaded to total
            }

        assertEquals(listOf("/embed/playlist/abc"), requests)
        assertEquals("spotify:playlist:abc", playlist.uri)
        assertEquals("Road Trip", playlist.name)
        assertEquals("https://img.test/cover", playlist.image)
        assertEquals(listOf("Song 1", "Song 2"), playlist.tracks.map { it.title })
        assertEquals(listOf("Artist 1", "Artist 2"), playlist.tracks.map { it.artist })
        assertEquals(2 to 2, progress.last())
        assertFalse(playlist.reachedTrackLimit)
    }

    @Test
    fun `playlist over one hundred tracks continues through pathfinder paging`() = runBlocking {
        var pathfinderBodies = mutableListOf<String>()
        val importer =
            importer { request ->
                when (request.url.encodedPath) {
                    "/embed/playlist/long" -> respondHtml(embedHtml(100, accessToken = "anon-token"))
                    "/v1/clienttoken" -> respondJson("""{"granted_token":{"token":"client-token"}}""")
                    "/pathfinder/v2/query" -> {
                        pathfinderBodies += request.body.toByteArray().decodeToString()
                        assertEquals("Bearer anon-token", request.headers[HttpHeaders.Authorization])
                        assertEquals("client-token", request.headers["client-token"])
                        assertEquals("WebPlayer", request.headers["app-platform"])
                        respondJson(playlistPage(101..120, totalCount = 120))
                    }

                    else -> error("Unexpected request ${request.url}")
                }
            }

        val playlist = importer.loadPlaylist("spotify:playlist:long")

        assertEquals(120, playlist.tracks.size)
        assertEquals("Song 1", playlist.tracks.first().title)
        assertEquals("Song 120", playlist.tracks.last().title)
        assertEquals(1, pathfinderBodies.size)
        val variables =
            Json
                .parseToJsonElement(pathfinderBodies.single())
                .jsonObject["variables"]!!
                .jsonObject
        assertEquals("spotify:playlist:long", variables["uri"]!!.jsonPrimitive.content)
        assertEquals(100, variables["offset"]!!.jsonPrimitive.int)
        assertEquals(50, variables["limit"]!!.jsonPrimitive.int)
        assertFalse(playlist.reachedTrackLimit)
    }

    @Test
    fun `album links do not paginate`() = runBlocking {
        var requests = 0
        val importer =
            importer { request ->
                requests++
                assertEquals("/embed/album/xyz", request.url.encodedPath)
                respondHtml(embedHtml(trackCount = 3, title = "An Album"))
            }
        val album = importer.loadPlaylist("https://open.spotify.com/album/xyz")
        assertEquals("spotify:album:xyz", album.uri)
        assertEquals("An Album", album.name)
        assertEquals(3, album.tracks.size)
        assertEquals(1, requests, "album import never calls Pathfinder")
    }

    @Test
    fun `invalid links fail before any request`() = runBlocking {
        var called = false
        val importer =
            importer {
                called = true
                respondHtml("")
            }
        assertFailsWith<IllegalArgumentException> { importer.loadPlaylist("https://example.com/playlist/abc") }
        assertFalse(called)
    }

    @Test
    fun `missing embed payload and http failures surface as spotify errors`() = runBlocking {
        val missing = importer { respondHtml("<html><body>no payload</body></html>") }
        assertFailsWith<SpotifyException> { missing.loadPlaylist("spotify:playlist:abc") }

        val notFound =
            importer {
                respond("not found", HttpStatusCode.NotFound)
            }
        assertFailsWith<SpotifyException> { notFound.loadPlaylist("spotify:playlist:abc") }
        Unit
    }

    @Test
    fun `bare twenty two character id is treated as a playlist`() = runBlocking {
        val importer = importer { request ->
            assertEquals("/embed/playlist/0123456789abcdefghijkl", request.url.encodedPath)
            respondHtml(embedHtml(trackCount = 1))
        }
        assertEquals("spotify:playlist:0123456789abcdefghijkl", importer.loadPlaylist("0123456789abcdefghijkl").uri)
    }

    private fun importer(
        handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ): SpotifyLinkImporter {
        val http =
            HttpClient(MockEngine { request -> handler(request) }) {
                expectSuccess = false
                followRedirects = false
            }
        return SpotifyLinkImporter(http)
    }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondHtml(html: String) =
        respond(
            content = html,
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, "text/html"),
        )

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(json: String) =
        respond(
            content = json,
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )

    private fun embedHtml(
        trackCount: Int,
        accessToken: String? = null,
        title: String = "Road Trip",
    ): String {
        val tracks =
            (1..trackCount).joinToString(",") { index ->
                """{"title":"Song $index","subtitle":"Artist $index"}"""
            }
        val settings =
            accessToken?.let {
                ""","settings":{"session":{"accessToken":"$it"}}"""
            }.orEmpty()
        return """
            <html><body><script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{"name":"$title",
              "coverArt":{"sources":[{"url":"https://img.test/cover"}]},
              "trackList":[$tracks]}}$settings}}}}
            </script></body></html>
        """.trimIndent()
    }

    private fun playlistPage(
        range: IntRange,
        totalCount: Int,
    ): String {
        val items =
            range.joinToString(",") { index ->
                """{"itemV2":{"data":{"uri":"spotify:track:$index","name":"Song $index",
                   "__typename":"Track","artists":{"items":[{"profile":{"name":"Artist $index"}}]},
                   "duration":{"totalMilliseconds":200000}}}}"""
            }
        return """{"data":{"playlistV2":{"content":{"totalCount":$totalCount,"items":[$items]}}}}"""
    }
}
