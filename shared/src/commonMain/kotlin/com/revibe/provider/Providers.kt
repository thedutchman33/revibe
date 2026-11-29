package com.revibe.provider

/**
 * Enrichment contracts. They are deliberately independent of InnerTubeX: a
 * provider may add a cover, tags or lyrics, but it can never replace playback,
 * the catalog or the native queue.
 */
interface ArtworkProvider {
    val id: String
    suspend fun artwork(query: ArtworkQuery): ArtworkCandidate?
}

data class ArtworkQuery(
    val artist: String,
    val album: String,
    val title: String,
    val durationMs: Long,
    val releaseMbid: String? = null,
    val recordingMbid: String? = null,
)

data class ArtworkCandidate(
    val url: String,
    val provider: String,
    val matchedBy: String,
    val width: Int? = null,
    val height: Int? = null,
)

data class TrackMetadata(
    val recordingMbid: String? = null,
    val releaseMbid: String? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
)
