package com.revibe.library

import com.revibe.model.PlayedPlaylist
import com.revibe.model.PlayedTrack
import com.revibe.model.Playlist

/**
 * Resolves the playlist cards shown in Recently played.
 *
 * Explicit playlist plays are always included. YouTube also reports playlist and
 * mix IDs as a track's album, so a song played from one of those must not become
 * a fake album card. When that playlist/mix matches a library playlist by name,
 * the real playlist is shown instead and keeps its own artwork.
 */
object RecentPlaylists {
    private const val YOUTUBE_PLAYLIST_PREFIX = "ytm:playlist:"

    fun from(
        playlists: List<Playlist>,
        played: List<PlayedPlaylist>,
        history: List<PlayedTrack>,
        limit: Int = 8,
    ): List<PlayedPlaylist> {
        if (limit <= 0) return emptyList()

        val currentById = playlists.associateBy { it.id }
        val byName = playlists.associateBy { normalize(it.name) }
        val recentById = linkedMapOf<String, PlayedPlaylist>()

        played.forEach { entry ->
            val playlist = currentById[entry.playlist.id] ?: entry.playlist
            recentById[playlist.id] = PlayedPlaylist(
                playlist = playlist,
                artworkUrl = entry.artworkUrl ?: playlist.artworkUrl,
                playedAt = entry.playedAt,
            )
        }

        history.forEach { entry ->
            if (!entry.track.albumId.orEmpty().startsWith(YOUTUBE_PLAYLIST_PREFIX)) return@forEach
            val playlist = byName[normalize(entry.track.album)] ?: return@forEach
            val existing = recentById[playlist.id]
            if (existing == null || entry.playedAt > existing.playedAt) {
                recentById[playlist.id] = PlayedPlaylist(
                    playlist = playlist,
                    artworkUrl = playlist.artworkUrl,
                    playedAt = entry.playedAt,
                )
            }
        }

        return recentById.values
            .sortedByDescending { it.playedAt }
            .take(limit)
    }

    private fun normalize(value: String): String = value.trim().lowercase()
}
