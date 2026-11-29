package com.revibe.image

/**
 * A stable identity for one piece of artwork.
 *
 * Catalogue URLs change all the time without the image changing: YouTube appends
 * a signed size directive, image CDNs add expiry tokens and YouTube video frames
 * have several renditions. Feeding the display URL straight to an image cache
 * therefore misses offline and after a URL refresh. This key strips only the
 * volatile parts and keeps the part that identifies the picture.
 *
 * The same key is used for Coil's memory/disk cache and for Revibe's retained
 * fallback files, so every surface resolves the same cover even when the
 * catalogue hands us a differently sized or freshly signed URL.
 */
fun canonicalArtworkKey(url: String): String {
    val raw = url.trim().substringBefore('#')
    if (raw.isEmpty()) return raw

    if (raw.startsWith("content://", ignoreCase = true) ||
        raw.startsWith("file:", ignoreCase = true) ||
        raw.startsWith("android.resource:", ignoreCase = true)
    ) {
        return raw
    }
    if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) {
        return raw
    }

    // All YouTube video renditions (mq/hq/sd/maxres, jpg/webp) share one picture.
    YOUTUBE_VIDEO_ID.find(raw)?.let { match ->
        return "yt-video:${match.groupValues[1]}"
    }

    val schemeEnd = raw.indexOf("://") + 3
    val authorityEnd = raw.indexOf('/', schemeEnd).let { if (it == -1) raw.length else it }
    val authority = raw.substring(schemeEnd, authorityEnd).lowercase()
    var path = raw.substring(authorityEnd).substringBefore('?')
    val query = raw.substringAfter('?', missingDelimiterValue = "")

    // Google/YouTube image hosts append `=w544-h544-l90-rj` or `=s800` to the
    // path. That is a rendition directive, not part of the image identity.
    if (GOOGLE_IMAGE_HOSTS.any { authority == it || authority.endsWith(".$it") }) {
        path = path.substringBefore('=')
    }

    val stableQuery = query
        .split('&')
        .filter { it.isNotBlank() }
        .mapNotNull { part ->
            val name = part.substringBefore('=').lowercase()
            if (name in VOLATILE_QUERY_PARAMS) null else part
        }
        .sorted()
        .joinToString("&")

    return buildString {
        append("https://")
        append(authority)
        append(path)
        if (stableQuery.isNotEmpty()) {
            append('?')
            append(stableQuery)
        }
    }
}

/**
 * Cache key for a lower-quality fallback rendition. The primary rendition keeps
 * [canonicalArtworkKey] so a URL change still hits the cache; a fallback is kept
 * separate so an `hqdefault` image can never poison the full-resolution entry.
 */
fun fallbackArtworkKey(url: String, candidateIndex: Int): String =
    "${canonicalArtworkKey(url)}#fallback-$candidateIndex"

private val YOUTUBE_VIDEO_ID = Regex("""/vi(?:_webp)?/([A-Za-z0-9_-]{6,})/""")

private val GOOGLE_IMAGE_HOSTS = listOf(
    "googleusercontent.com",
    "ggpht.com",
    "ytimg.com",
)

/**
 * Query parameters that identify a request, a signature or a rendition rather
 * than the image itself. Stable query parameters are kept and sorted so two
 * equivalent URLs produce one key.
 */
private val VOLATILE_QUERY_PARAMS = setOf(
    "sig",
    "signature",
    "expires",
    "expire",
    "expiry",
    "token",
    "access_token",
    "policy",
    "key-pair-id",
    "awsaccesskeyid",
    "x-amz-algorithm",
    "x-amz-credential",
    "x-amz-date",
    "x-amz-expires",
    "x-amz-security-token",
    "x-amz-signature",
    "x-goog-algorithm",
    "x-goog-credential",
    "x-goog-date",
    "x-goog-expires",
    "x-goog-signature",
    "s",
    "w",
    "h",
    "size",
    "width",
    "height",
    "quality",
    "q",
    "dpr",
    "crop",
    "fit",
    "fm",
    "format",
    "auto",
    "sqp",
    "rs",
    "usqp",
)
