package com.revibe.imports

import com.revibe.model.Track

enum class MatchStatus(val label: String) {
    MATCHED("Matched"),
    NEEDS_REVIEW("Needs review"),
    UNMATCHED("Unmatched"),
    UNSUPPORTED("Unsupported"),
    ALREADY_IMPORTED("Already imported"),
}

/** One source row, before catalog matching. */
data class SourceTrack(
    val position: Int,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val isrc: String? = null,
    val spotifyId: String? = null,
    val spotifyUri: String? = null,
    val durationMs: Long = 0,
    val sourceKey: String? = null,
) {
    val displayName: String get() = if (artist.isBlank()) title else "$title — $artist"
}

data class MatchedTrack(
    val source: SourceTrack,
    val track: Track?,
    val status: MatchStatus,
    /** 0..1 confidence derived from title, artist, album, duration and version markers. */
    val confidence: Float,
    val note: String = "",
    val selected: Boolean = true,
)

data class SourceHistoryEvent(
    val sourceKey: String,
    val timestampMs: Long,
    val track: SourceTrack,
    val playedMs: Long,
    val completed: Boolean,
    val skipped: Boolean,
    val shuffle: Boolean? = null,
    val platform: String? = null,
    val reasonStart: String? = null,
    val reasonEnd: String? = null,
    /** Original Spotify event/play id when the export provides one. */
    val sourceEventId: String? = null,
    /** "account" or "extended" — used only to pair overlapping exports. */
    val sourcePackage: String = "account",
)

data class SourceSearch(
    val sourceKey: String,
    val query: String,
    val timestampMs: Long,
    val platform: String? = null,
    val resultUris: List<String> = emptyList(),
)

/** A Spotify playlist loaded live from the web player, before any catalog writes. */
data class SpotifyPlaylistPreview(
    val sourceId: String,
    val name: String,
    val description: String = "",
    val coverUrl: String? = null,
    val tracks: List<MatchedTrack> = emptyList(),
    val reachedTrackLimit: Boolean = false,
) {
    val matchedCount: Int
        get() = tracks.count { it.status == MatchStatus.MATCHED || it.status == MatchStatus.NEEDS_REVIEW }
    val unmatchedCount: Int get() = tracks.size - matchedCount
    val selectedCount: Int get() = tracks.count { it.selected && it.track != null }
}

data class ImportProgress(
    val stage: String,
    val current: Int = 0,
    val total: Int = 0,
) {
    val fraction: Float get() = if (total <= 0) 0f else (current.toFloat() / total).coerceIn(0f, 1f)
}

data class ImportSummary(
    val primaryPlaylistId: String? = null,
    /** Name of the playlist this import wrote to, when one was created or appended to. */
    val playlistName: String? = null,
    val playlistsCreated: Int = 0,
    val playlistsSkipped: Int = 0,
    val tracksAdded: Int = 0,
    /** Source rows whose catalog match was close but not exact, selected for import or not. */
    val needsReview: Int = 0,
    val likedTracksAdded: Int = 0,
    val albumsAdded: Int = 0,
    val artistsAdded: Int = 0,
    val historyAdded: Int = 0,
    val historySkipped: Int = 0,
    val searchesAdded: Int = 0,
    val unmatched: List<SourceTrack> = emptyList(),
    val alreadyImported: Int = 0,
    val notes: List<String> = emptyList(),
)
