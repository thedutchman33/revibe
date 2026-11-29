package com.revibe.android

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.revibe.AndroidDataReset
import com.revibe.data.AndroidLibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Android reset clears only this app's private database, preferences and caches;
 * the next store opens on an empty schema.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidDataResetTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("revibe.db")
        File(context.applicationInfo.dataDir, "shared_prefs/revibe.account.xml").delete()
    }

    @After
    fun tearDown() {
        context.deleteDatabase("revibe.db")
    }

    @Test
    fun resetClearsDatabaseSessionArtworkCachesAndPreferences() = runBlocking {
        val store = AndroidLibraryStore(context, Dispatchers.IO)
        store.createPlaylist("Old library")
        store.close()

        context.getSharedPreferences("revibe.account", Context.MODE_PRIVATE)
            .edit()
            .putString("session", "ciphertext")
            .commit()
        context.getSharedPreferences("revibe_updates", Context.MODE_PRIVATE)
            .edit()
            .putString("state", "{}")
            .commit()

        val retained = File(context.filesDir, "artwork-retained").apply { mkdirs() }
        File(retained, "cover.webp").writeText("art")
        val audioCache = File(context.cacheDir, "audio-cache").apply { mkdirs() }
        File(audioCache, "track.part").writeText("audio")
        val updateCache = File(context.cacheDir, "updates").apply { mkdirs() }
        File(updateCache, "update.apk").writeText("apk")

        AndroidDataReset(context, AndroidLibraryStore(context, Dispatchers.IO)).clearLocalData()

        assertFalse(
            "shared preferences are deleted",
            File(context.applicationInfo.dataDir, "shared_prefs/revibe.account.xml").exists(),
        )
        assertFalse(
            "update preferences are deleted",
            File(context.applicationInfo.dataDir, "shared_prefs/revibe_updates.xml").exists(),
        )
        assertFalse("retained artwork is deleted", retained.exists())
        assertFalse("audio cache is deleted", audioCache.exists())
        assertFalse("downloaded updates are deleted", updateCache.exists())

        val fresh = AndroidLibraryStore(context, Dispatchers.IO)
        try {
            assertTrue("a fresh database starts empty", fresh.playlists().isEmpty())
        } finally {
            fresh.close()
        }
    }
}
