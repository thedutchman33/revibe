package com.revibe.data

import com.revibe.DesktopDataReset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The desktop reset must remove every store ReVibe owns without touching other
 * files that may share an overridden REVIBE_HOME, and must leave a database
 * that starts empty on the next launch.
 */
class DesktopDataResetTest {

    @Test
    fun resetDeletesOwnedDataAndLeavesUnrelatedFiles() = runBlocking {
        val directory = Files.createTempDirectory("revibe-reset-test").toFile()
        val database = File(directory, "revibe.db")
        val store = JdbcLibraryStore(database, Dispatchers.IO)
        store.createPlaylist("Old library")
        File(directory, "account.session").writeText("encrypted session")
        File(directory, "cache/art").mkdirs()
        File(directory, "cache/art/cover.jpg").writeText("art")
        File(directory, "updates").mkdirs()
        File(directory, "updates/state.json").writeText("{}")
        File(directory, "keep-me.txt").writeText("not ReVibe data")

        try {
            DesktopDataReset(directory, store).clearLocalData()

            assertFalse("SQLite database is deleted", database.exists())
            assertFalse("WAL sidecar is deleted", File(directory, "revibe.db-wal").exists())
            assertFalse("saved session is deleted", File(directory, "account.session").exists())
            assertFalse("artwork cache is deleted", File(directory, "cache").exists())
            assertFalse("update downloads are deleted", File(directory, "updates").exists())
            assertTrue("unrelated files survive", File(directory, "keep-me.txt").isFile)
            assertTrue("data directory still exists", directory.isDirectory)

            val fresh = JdbcLibraryStore(database, Dispatchers.IO)
            try {
                assertTrue("a fresh database starts empty", fresh.playlists().isEmpty())
            } finally {
                fresh.close()
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
