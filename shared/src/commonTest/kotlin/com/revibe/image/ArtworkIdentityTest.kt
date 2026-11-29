package com.revibe.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ArtworkIdentityTest {

    @Test
    fun googleArtworkSizesAndTrackingSuffixesShareOneIdentity() {
        val small = canonicalArtworkKey("https://lh3.googleusercontent.com/cover-token=w256-h256-l90-rj")
        val large = canonicalArtworkKey("https://lh3.googleusercontent.com/cover-token=w1200-h1200-l90-rj")
        val bare = canonicalArtworkKey("https://lh3.googleusercontent.com/cover-token")

        assertEquals(bare, small)
        assertEquals(bare, large)
    }

    @Test
    fun youtubeVideoRenditionsShareOneIdentity() {
        val maxres = canonicalArtworkKey("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg")
        val hq = canonicalArtworkKey("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg")
        val webp = canonicalArtworkKey("https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/mqdefault.webp")

        assertEquals("yt-video:dQw4w9WgXcQ", maxres)
        assertEquals(maxres, hq)
        assertEquals(maxres, webp)
    }

    @Test
    fun signedAndSizedVariantsShareOneIdentity() {
        val first = canonicalArtworkKey(
            "https://cdn.example.test/art/cover.jpg?X-Amz-Signature=aaa&X-Amz-Date=20260101&width=640",
        )
        val second = canonicalArtworkKey(
            "https://cdn.example.test/art/cover.jpg?width=1280&X-Amz-Signature=bbb&X-Amz-Date=20260202",
        )

        assertEquals("https://cdn.example.test/art/cover.jpg", first)
        assertEquals(first, second)
    }

    @Test
    fun stableQueryParametersAreKept() {
        val key = canonicalArtworkKey("https://images.example.test/cover?id=42&size=large&token=abc")
        assertEquals("https://images.example.test/cover?id=42", key)
    }

    @Test
    fun differentImagesKeepDifferentIdentities() {
        val one = canonicalArtworkKey("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg")
        val two = canonicalArtworkKey("https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg")
        assertNotEquals(one, two)
    }

    @Test
    fun localArtworkKeepsItsOwnIdentity() {
        val content = "content://media/external/audio/albumart/77"
        assertEquals(content, canonicalArtworkKey(content))
        assertTrue(canonicalArtworkKey("/storage/emulated/0/Music/a.jpg").endsWith("a.jpg"))
    }

    @Test
    fun fallbackKeysDoNotCollideWithPrimaryCache() {
        val url = "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg"
        assertNotEquals(canonicalArtworkKey(url), fallbackArtworkKey(url, 1))
    }
}
