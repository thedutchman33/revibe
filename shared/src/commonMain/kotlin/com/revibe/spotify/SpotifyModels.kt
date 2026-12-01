/*
 * Ported from Metrolist (GPL-3.0), commit 647341a (meow.nyx.spotlib / spotifyimport).
 * Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.spotify

import com.revibe.platform.currentTimeMillis
import kotlinx.serialization.Serializable

@Serializable
enum class SpotifyPlaylistSource { PLAYLIST, LIKED_SONGS }

@Serializable
data class SpotifyPlaylistMeta(
    val uri: String,
    val name: String,
    val owner: String? = null,
    val description: String = "",
    val image: String? = null,
    val folderPath: List<String> = emptyList(),
    val source: SpotifyPlaylistSource = SpotifyPlaylistSource.PLAYLIST,
    val trackCount: Int = 0,
)

@Serializable
data class SpotifyTrackItem(
    val uri: String,
    val name: String,
    val type: String = "Track",
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val albumUri: String? = null,
    val albumArtists: List<String> = emptyList(),
    val releaseDate: String? = null,
    val durationMs: Long? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val explicit: Boolean? = null,
    val isLocal: Boolean = false,
    val isPlayable: Boolean? = null,
    val addedAt: String? = null,
    val addedBy: String? = null,
    val position: Int = 0,
)

@Serializable
data class SpotifyAccountProfile(
    val name: String? = null,
    val username: String? = null,
    val uri: String? = null,
    val avatar: String? = null,
)

/**
 * A session harvested from Spotify's own web player by the sign-in surface.
 * The access token was minted by the page itself, which is what Pathfinder
 * accepts; Revibe does not re-sign `/api/token`.
 */
@Serializable
data class SpotifyBrowserSession(
    val spDc: String,
    val spT: String = "",
    val accessToken: String,
    val accessTokenExpiresAtMs: Long? = null,
    val clientId: String? = null,
    val clientVersion: String = "",
)

@Serializable
data class SpotifySession(
    val spDc: String = "",
    /** Device cookie Spotify sets on /api/token; used as the client-token device_id. */
    val spT: String = "",
    val accessToken: String? = null,
    val accessTokenExpiresAtMs: Long? = null,
    val clientToken: String? = null,
    val clientTokenFetchedAtMs: Long? = null,
    /** Client id and version reported by the web player when the token was harvested. */
    val clientId: String? = null,
    val clientVersion: String = "",
) {
    val hasLoginCookie: Boolean get() = spDc.isNotBlank()

    val accessTokenValid: Boolean
        get() = accessToken != null &&
            (accessTokenExpiresAtMs == null ||
                currentTimeMillis() < accessTokenExpiresAtMs - 60_000)

    val clientTokenValid: Boolean
        get() = clientToken != null &&
            (clientTokenFetchedAtMs == null ||
                currentTimeMillis() - clientTokenFetchedAtMs < 13L * 24 * 3600_000)
}

fun SpotifyBrowserSession.toSpotifySession(): SpotifySession =
    SpotifySession(
        spDc = spDc,
        spT = spT,
        accessToken = accessToken,
        accessTokenExpiresAtMs = accessTokenExpiresAtMs,
        clientId = clientId,
        clientVersion = clientVersion,
    )

/**
 * A playlist loaded from Spotify before catalog matching. The Spotify URI is
 * never treated as a playable id; it only identifies the source for idempotency.
 */
data class SpotifyLoadedPlaylist(
    val uri: String,
    val name: String,
    val description: String = "",
    val image: String? = null,
    val tracks: List<SpotifyImportTrack> = emptyList(),
    val reachedTrackLimit: Boolean = false,
)

/** Playlist name and size read from the embed page before an import starts. */
data class SpotifyLinkInfo(
    val uri: String,
    val name: String,
    val coverUrl: String? = null,
    /** Exact track count, or null when Spotify only returned a truncated page. */
    val trackCount: Int? = null,
)

data class SpotifyImportTrack(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSeconds: Long? = null,
)

open class SpotifyException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

open class SpotifyAuthException(
    message: String,
    cause: Throwable? = null,
) : SpotifyException(message, cause)

class SpotifySessionExpiredException(
    message: String,
    cause: Throwable? = null,
) : SpotifyAuthException(message, cause)
