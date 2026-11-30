/*
 * Ported from Metrolist (GPL-3.0), commit 647341a (meow.nyx.spotlib / spotifyimport).
 * Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Extracts only the long-lived `sp_dc` session cookie from a Cookie header. */
fun spotifySessionCookie(cookieHeader: String?): String? =
    cookieHeader
        ?.split(';')
        ?.firstNotNullOfOrNull { part ->
            val separator = part.indexOf('=')
            if (separator <= 0 || part.substring(0, separator).trim() != "sp_dc") {
                null
            } else {
                part.substring(separator + 1).trim().takeIf(String::isNotEmpty)
            }
        }

/** Reads a named cookie value from a list of Set-Cookie headers. */
internal fun spotifySetCookie(setCookieHeaders: List<String>?, name: String): String? =
    setCookieHeaders?.firstNotNullOfOrNull { header ->
        val pair = header.substringBefore(';')
        val separator = pair.indexOf('=')
        if (separator <= 0 || pair.substring(0, separator).trim() != name) {
            null
        } else {
            pair.substring(separator + 1).trim().takeIf(String::isNotEmpty)
        }
    }

/** Parses the WebView2 helper's `{"spotifyCookie":"…"}` payload. */
internal fun spotifyCookieFromHelperPayload(payload: String): String? =
    runCatching {
        Json
            .parseToJsonElement(payload)
            .jsonObject["spotifyCookie"]
            ?.jsonPrimitive
            ?.contentOrNull
            ?.trim()
            ?.takeIf(String::isNotEmpty)
    }.getOrNull()

/**
 * Parses the full WebView2 helper payload: the session cookie, the token the
 * real web player minted, and the client metadata that token is bound to.
 */
internal fun spotifyBrowserSessionFromHelperPayload(payload: String): SpotifyBrowserSession? =
    runCatching {
        val root = Json.parseToJsonElement(payload).jsonObject
        fun text(name: String): String? =
            root[name]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

        val cookie = text("spotifyCookie") ?: return null
        val accessToken = text("accessToken") ?: return null
        SpotifyBrowserSession(
            spDc = cookie,
            spT = text("spotifyDeviceId").orEmpty(),
            accessToken = accessToken,
            accessTokenExpiresAtMs = root["accessTokenExpiresAtMs"]?.jsonPrimitive?.longOrNull,
            clientId = text("clientId"),
            clientVersion = text("clientVersion").orEmpty(),
        )
    }.getOrNull()
