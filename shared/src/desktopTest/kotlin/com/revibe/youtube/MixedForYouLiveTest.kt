package com.revibe.youtube

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Live proof that local My Mix cards are backed by real YouTube Music radio
 * queues, not editorial playlists or locally assembled track lists.
 */
class MixedForYouLiveTest {

    @Test
    fun `history builds RDAMVM mixes whose detail is playable`() = runBlocking {
        val source = YouTubeTestHarness.source
        val history = source.searchTracks("arijit singh", "IN", 8)
        assertTrue(history.isNotEmpty(), "Live search returned no seed tracks")

        val mixes = source.mixesForHistory(history, limit = 3)
        println(
            "MIXED_FOR_YOU " + mixes.joinToString(" | ") { mix ->
                "${mix.title} / ${mix.artist} (tracks=${mix.trackCount}, id=${mix.id})"
            },
        )

        assertTrue(mixes.isNotEmpty(), "History produced no My Mix cards")
        assertEquals(mixes.map { it.id }.distinct().size, mixes.size, "Duplicate mix ids")
        assertTrue(mixes.all { it.id.startsWith("ytm:playlist:RDAMVM") }, "A mix was not an RDAMVM radio queue")
        assertTrue(mixes.all { it.isPlaylist }, "A mix lost its playlist marker")
        assertTrue(mixes.all { it.trackCount > 1 }, "A mix has no real queue")

        val detail = source.album(mixes.first().id, "IN")
        println("MIXED_FOR_YOU_DETAIL title=${detail.album.title} tracks=${detail.tracks.size}")
        assertTrue(detail.album.isPlaylist, "Radio queue detail is not a playlist")
        assertTrue(detail.tracks.isNotEmpty(), "Radio queue detail returned no tracks")
    }
}
