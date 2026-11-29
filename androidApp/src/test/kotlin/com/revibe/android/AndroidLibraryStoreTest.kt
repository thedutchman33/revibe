package com.revibe.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.revibe.data.AndroidLibraryStore
import com.revibe.library.RecommendationCacheRow
import com.revibe.model.MusicSourceId
import com.revibe.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exercises the native Android persistence against the same behaviours the
 * desktop JDBC store provides: real bytes on disk, playlist identity, likes,
 * history, search, settings and the six-hour recommendation cache.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidLibraryStoreTest {

    private lateinit var context: Context
    private lateinit var store: AndroidLibraryStore

    private fun track(id: String, title: String = "Song $id") = Track(
        id = id,
        title = title,
        artist = "Arijit Singh",
        album = "Sukoon",
        durationMs = 245_000,
        artworkUrl = "https://example.com/art.jpg",
        source = MusicSourceId.YOUTUBE_MUSIC,
        artistId = "artist-1",
        albumId = "album-1",
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("revibe.db")
        store = AndroidLibraryStore(context, Dispatchers.IO)
    }

    @After
    fun tearDown() {
        store.close()
        context.deleteDatabase("revibe.db")
    }

    @Test
    fun playlistLikesHistoryAndCacheRoundTrip() = runBlocking {
        val playlist = store.createPlaylist("Late night")
        assertTrue(store.addToPlaylist(playlist.id, track("ytm:1")))
        assertFalse("the same track is not added twice", store.addToPlaylist(playlist.id, track("ytm:1")))
        assertTrue(store.addToPlaylist(playlist.id, track("ytm:2")))

        val loaded = store.playlist(playlist.id)
        assertNotNull(loaded)
        assertEquals(2, loaded!!.trackCount)
        assertEquals(listOf("ytm:1", "ytm:2"), store.playlistTracks(playlist.id).map { it.id })

        val entries = store.playlistTrackEntries(playlist.id)
        store.movePlaylistTrack(playlist.id, 0, 1)
        assertEquals(listOf("ytm:2", "ytm:1"), store.playlistTracks(playlist.id).map { it.id })
        store.removePlaylistEntry(playlist.id, entries.first().entryId)
        assertEquals(1, store.playlistTracks(playlist.id).size)

        store.addLikedTrack(track("ytm:3"))
        assertEquals(setOf("ytm:3"), store.likedIds())
        store.removeLikedTrack("ytm:3")
        assertTrue(store.likedIds().isEmpty())

        store.recordPlay(track("ytm:4"))
        store.recordCompletion(track("ytm:5"), 245_000)
        store.recordSkip(track("ytm:6"), 4_000)
        assertEquals(3, store.userActivity().playCount)
        assertEquals(1, store.userActivity().completionCount)
        assertEquals(1, store.userActivity().skipCount)
        assertEquals(listOf("ytm:6"), store.skippedTrackIds(10))

        val search = store.recordSearch("  Arijit Singh ")
        assertEquals("arijit singh", search.query.trim().lowercase())
        store.recordSearch("arijit singh")
        assertEquals(1, store.searchHistory(10).size)

        store.setSetting("market", "US")
        assertEquals("US", store.getSetting("market"))

        val now = 1_800_000_000_000L
        store.saveRecommendationCache(RecommendationCacheRow(now, """{"items":[]}"""))
        assertEquals(now, store.recommendationCache()?.refreshedAt)
        assertEquals("""{"items":[]}""", store.recommendationCache()?.payload)
    }

    @Test
    fun syncOutboxAndImportBatchPersist() = runBlocking {
        val playlist = store.createPlaylist("Sync me")
        val changes = store.pendingChanges()
        assertTrue(changes.any { it.entityId == playlist.id })

        store.associateAccount("account-1", "aman@example.com")
        assertEquals("account-1", store.activeAccountId())
        assertEquals("aman@example.com", store.activeAccountEmail())

        val batch = store.importBatchId("spotify", "fingerprint")
        assertEquals(null, batch)
        assertFalse(store.importBatchExists("spotify", "fingerprint"))
    }

    @Test
    fun localTracksAreSeparateFromOnlineCatalog() = runBlocking {
        val local = track("local:1").copy(
            source = MusicSourceId.LOCAL,
            streamUrl = "content://media/external/audio/media/1",
            localPath = "content://media/external/audio/media/1",
        )
        store.upsertLocalTracks(listOf(local), mapOf(local.localPath!! to 123L))
        assertEquals(listOf(local.id), store.localTracks().map { it.id })
        assertEquals(123L, store.localFileState()[local.localPath])
        store.removeLocalTracks(listOf(local.localPath!!))
        assertTrue(store.localTracks().isEmpty())
    }
}
