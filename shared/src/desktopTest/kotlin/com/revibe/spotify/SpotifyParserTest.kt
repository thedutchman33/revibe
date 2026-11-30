package com.revibe.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpotifyParserTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `library page reads playlist folder and liked songs`() {
        val page =
            obj(
                """
                {"data":{"me":{"libraryV3":{"totalCount":3,"items":[
                  {"item":{"__typename":"PlaylistResponseWrapper","data":{
                    "uri":"spotify:playlist:abc","name":"Road Trip",
                    "ownerV2":{"data":{"name":"Aman"}},"description":"Songs",
                    "images":{"items":[{"sources":[{"url":"https://i.scdn.co/image/abc"}]}]}
                  }}},
                  {"item":{"__typename":"LibraryFolderResponseWrapper","data":{
                    "uri":"spotify:folder:xyz","name":"Drive"
                  }}},
                  {"item":{"__typename":"LibraryPseudoPlaylistResponseWrapper","data":{
                    "uri":"spotify:collection:tracks","name":"Liked Songs","count":"42"
                  }}}
                ]}}}}
                """.trimIndent(),
            )

        val parsed = parseSpotifyLibraryPage(page, emptyList())

        assertEquals("Road Trip", parsed.playlists.single().name)
        assertEquals("Aman", parsed.playlists.single().owner)
        assertEquals("https://i.scdn.co/image/abc", parsed.playlists.single().image)
        assertEquals("spotify:folder:xyz" to "Drive", parsed.folders.single())
        assertEquals(SpotifyPlaylistSource.LIKED_SONGS, parsed.likedSongs?.source)
        assertEquals(42, parsed.likedSongs?.trackCount)
        assertEquals(3, parsed.totalCount)
    }

    @Test
    fun `playlist contents reads track metadata and order`() {
        val page =
            obj(
                """
                {"data":{"playlistV2":{"content":{"totalCount":2,"items":[
                  {"addedAt":{"isoString":"2024-01-01T00:00:00Z"},"itemV2":{"data":{
                    "uri":"spotify:track:one","name":"Kesariya","__typename":"Track",
                    "artists":{"items":[{"profile":{"name":"Arijit Singh"}},{"profile":{"name":"Pritam"}}]},
                    "albumOfTrack":{"name":"Brahmastra","uri":"spotify:album:brahmastra","date":{"isoString":"2022-09-09"}},
                    "duration":{"totalMilliseconds":268000},"trackNumber":1,"discNumber":1,
                    "contentRating":{"label":"EXPLICIT"},"playability":{"playable":true}
                  }}},
                  {"itemV2":{"data":{"uri":"spotify:track:two","name":"Episode","__typename":"Episode"}}}
                ]}}}}
                """.trimIndent(),
            )

        val (items, total) = parseSpotifyPlaylistContentsPage(page)

        assertEquals(2, items.size)
        assertEquals(2, total)
        val first = items.first()
        assertEquals("Kesariya", first.name)
        assertEquals(listOf("Arijit Singh", "Pritam"), first.artists)
        assertEquals("Brahmastra", first.album)
        assertEquals(268_000L, first.durationMs)
        assertEquals(true, first.explicit)
        assertEquals(true, first.isPlayable)
        assertEquals(1, first.position)
        assertEquals("2024-01-01T00:00:00Z", first.addedAt)
    }

    @Test
    fun `liked songs accepts the older track wrapper`() {
        val page =
            obj(
                """
                {"data":{"me":{"library":{"tracks":{"totalCount":1,"items":[
                  {"track":{"data":{"uri":"spotify:track:old","name":"Old Song","isPlayable":false,
                    "trackDuration":{"totalMilliseconds":123000}}}}
                ]}}}}}
                """.trimIndent(),
            )

        val (items, total) = parseSpotifyLikedSongsPage(page)

        assertEquals(1, total)
        assertEquals("Old Song", items.single().name)
        assertEquals(123_000L, items.single().durationMs)
        assertEquals(false, items.single().isPlayable)
    }

    @Test
    fun `tracks for import drops episodes and local files and keeps unavailable metadata`() {
        val tracks =
            listOf(
                SpotifyTrackItem("spotify:track:1", "Song", "Track", listOf("Artist"), "Album", durationMs = 200_000),
                SpotifyTrackItem("spotify:episode:1", "Podcast", "Episode"),
                SpotifyTrackItem("spotify:local:a:b:1", "Local", "Track", isLocal = true),
                SpotifyTrackItem("spotify:track:2", "Unavailable", "Track", listOf("Artist"), isPlayable = false),
            )

        val importable = SpotifyImportManager.tracksForImport(tracks)

        assertEquals(listOf("Song", "Unavailable"), importable.map { it.title })
        assertEquals(200L, importable.first().durationSeconds)
        assertEquals("Artist", importable.first().artist)
    }

    @Test
    fun `session cookie parser returns only sp dc`() {
        assertEquals("abc", spotifySessionCookie("sp_t=device; sp_dc=abc; other=1"))
        assertNull(spotifySessionCookie("sp_t=device; other=1"))
        assertNull(spotifySessionCookie("sp_dc="))
        assertNull(spotifySessionCookie(null))
    }

    @Test
    fun `session validity refreshes within a minute of expiry`() {
        val now = System.currentTimeMillis()
        val valid = SpotifySession(spDc = "x", accessToken = "t", accessTokenExpiresAtMs = now + 120_000)
        val expiring = valid.copy(accessTokenExpiresAtMs = now + 30_000)
        assertTrue(valid.accessTokenValid)
        assertTrue(!expiring.accessTokenValid)
    }
}
