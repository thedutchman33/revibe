package com.revibe.spotify

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsSpotifyBrowserLoginTest {
    @Test
    fun `helper is available when compose resources contain the executable`() {
        if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return
        val directory = Files.createTempDirectory("revibe-spotify-helper").toFile()
        val helper = File(directory, "revibe-wv2-helper.exe")
        helper.writeText("stub")
        val previous = System.getProperty("compose.application.resources.dir")
        System.setProperty("compose.application.resources.dir", directory.absolutePath)
        try {
            assertTrue(WindowsSpotifyBrowserLogin().isAvailable)
        } finally {
            if (previous == null) {
                System.clearProperty("compose.application.resources.dir")
            } else {
                System.setProperty("compose.application.resources.dir", previous)
            }
            directory.deleteRecursively()
        }
    }

    @Test
    fun `helper payload returns only the spotify session cookie`() {
        assertEquals("abc", spotifyCookieFromHelperPayload("""{"spotifyCookie":"abc"}"""))
        assertNull(spotifyCookieFromHelperPayload("""{"spotifyCookie":"  "}"""))
        assertNull(spotifyCookieFromHelperPayload("""{"other":"abc"}"""))
        assertNull(spotifyCookieFromHelperPayload("not json"))
    }
}
