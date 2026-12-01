package com.revibe.imports

import com.revibe.platform.currentTimeMillis
import com.revibe.catalog.CatalogRepository
import com.revibe.library.LibraryRepository
import com.revibe.spotify.SpotifyImportTrack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Orchestrates matching and commits imported music through the existing library
 * repositories. Nothing leaves the device except the catalog searches needed to match songs.
 */
class ImportRepository(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val store: ImportStore,
) {
    private val matcher = TrackMatcher(catalog)

    suspend fun importHistory(): List<ImportHistoryItem> = store.importHistory()

    suspend fun undoImport(importId: String): UndoImportResult = store.undoImport(importId)

    /** Matches a live Spotify playlist against the catalog without writing anything. */
    suspend fun matchSpotifyPlaylist(
        sourceId: String,
        name: String,
        description: String,
        coverUrl: String?,
        tracks: List<SpotifyImportTrack>,
        market: String,
        reachedTrackLimit: Boolean = false,
        onProgress: (ImportProgress) -> Unit = {},
    ): SpotifyPlaylistPreview {
        val sources =
            tracks.mapIndexed { index, track ->
                SourceTrack(
                    position = index + 1,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = (track.durationSeconds ?: 0L) * 1000L,
                    sourceKey = "$sourceId#$index",
                )
            }
        onProgress(ImportProgress("Matching tracks", 0, sources.size))
        val keys = sources.map { matcher.sourceKey(it) }
        // Matches saved by an earlier import skip the catalog entirely; ambiguous rows
        // are deliberately not persisted so they are re-checked against the catalog.
        val savedMatches =
            runCatching { store.savedMatches(SPOTIFY_SOURCE, keys) }.getOrDefault(emptyMap())
        // One catalog search per track is the slow part of a Spotify import.
        // Match a few at a time instead of serially; BitChord uses 4 slots, which
        // stays comfortably inside the catalog's tolerance while hiding latency.
        val matched =
            mapBoundedOrdered(
                count = sources.size,
                concurrency = MATCH_CONCURRENCY,
                onCompleted = { completed ->
                    if (completed % 4 == 0 || completed == sources.size) {
                        onProgress(ImportProgress("Matching tracks", completed, sources.size))
                    }
                },
            ) { index -> matcher.match(sources[index], market, savedMatches[keys[index]]) }
        runCatching {
            store.saveMatches(
                SPOTIFY_SOURCE,
                matched.mapIndexedNotNull { index, item ->
                    val track = item.track
                    if (item.status == MatchStatus.MATCHED && track != null) {
                        SavedMatch(keys[index], track, item.confidence, item.note)
                    } else {
                        null
                    }
                },
            )
        }
        return SpotifyPlaylistPreview(
            sourceId = sourceId,
            name = name,
            description = description,
            coverUrl = coverUrl,
            tracks = matched,
            reachedTrackLimit = reachedTrackLimit,
        )
    }

    /**
     * Writes one reviewed Spotify playlist into a new or existing Revibe playlist.
     * Tracks keep Spotify's order; the Spotify URI is only a provenance key.
     */
    suspend fun commitSpotifyPlaylist(
        preview: SpotifyPlaylistPreview,
        destinationPlaylistId: String?,
        newPlaylistName: String,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportSummary {
        val selected = preview.tracks.filter { it.selected && it.track != null }
        onProgress(ImportProgress("Adding tracks", 0, selected.size))
        val existingImportId = store.importBatchId(SPOTIFY_SOURCE, preview.sourceId)
        val importId = existingImportId ?: newImportId()
        var already = false
        var added = 0
        var skipped = 0
        val playlistId: String?
        if (destinationPlaylistId != null) {
            selected.forEachIndexed { index, item ->
                val track = item.track ?: return@forEachIndexed
                if (library.addToPlaylist(destinationPlaylistId, track)) added++ else skipped++
                if (index % 5 == 0) onProgress(ImportProgress("Adding tracks", index + 1, selected.size))
            }
            playlistId = destinationPlaylistId
        } else {
            val result =
                store.createImportedPlaylist(
                    sourcePlatform = SPOTIFY_SOURCE,
                    sourceId = preview.sourceId,
                    importId = importId,
                    name = newPlaylistName.ifBlank { preview.name },
                    description = preview.description.ifBlank { "Imported from Spotify" },
                    tracks = selected.mapNotNull { it.track },
                )
            already = result.alreadyImported
            added = result.tracksAdded
            skipped = result.duplicatesSkipped
            playlistId = result.playlistId
            if (playlistId != null && !preview.coverUrl.isNullOrBlank()) {
                library.setPlaylistCover(playlistId, preview.coverUrl)
            }
        }
        val targetName =
            if (destinationPlaylistId != null) {
                library.playlists().firstOrNull { it.id == destinationPlaylistId }?.name
            } else {
                (newPlaylistName.ifBlank { preview.name }).ifBlank { null }
            }
        val summary =
            ImportSummary(
                primaryPlaylistId = playlistId,
                playlistName = targetName,
                playlistsCreated = if (playlistId != null && destinationPlaylistId == null && !already) 1 else 0,
                tracksAdded = added,
                needsReview = preview.tracks.count { it.status == MatchStatus.NEEDS_REVIEW },
                unmatched = preview.tracks.filter { it.track == null }.map { it.source },
                alreadyImported = if (already) 1 else 0,
                notes =
                    buildList {
                        if (preview.reachedTrackLimit) {
                            add("Spotify returned more than 100,000 tracks; the rest were not imported.")
                        }
                        if (already) add("This Spotify playlist was imported before; existing mappings were skipped.")
                        val review = preview.tracks.count { it.status == MatchStatus.NEEDS_REVIEW }
                        if (review > 0) add("$review close matches need review; they stay unselected until you include them.")
                        if (skipped > 0) add("$skipped tracks were already in the destination playlist.")
                    },
            )
        store.recordImportBatch(
            ImportBatchRecord(
                importId = importId,
                sourcePlatform = SPOTIFY_SOURCE,
                fingerprint = preview.sourceId,
                importedAt = currentTimeMillis(),
                summary = summary.toString(),
                playlists = summary.playlistsCreated,
                tracks = summary.tracksAdded,
            ),
        )
        return summary
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").replace(Regex("\\s+"), " ").trim()

    private fun newImportId(): String =
        (1..4).joinToString("") { Random.nextLong().toULong().toString(16).padStart(16, '0') }

    companion object {
        const val SPOTIFY_SOURCE = "spotify"

        /** Concurrent catalog searches during matching; mirrors BitChord's cap. */
        internal const val MATCH_CONCURRENCY = 4
    }
}

/**
 * Runs [transform] for every index with bounded parallelism while returning the
 * results in index order. [onCompleted] is called from one coroutine only, so
 * UI progress updates stay sequential even though the work is parallel.
 */
internal suspend fun <T> mapBoundedOrdered(
    count: Int,
    concurrency: Int = 4,
    onCompleted: (completed: Int) -> Unit = {},
    transform: suspend (index: Int) -> T,
): List<T> {
    require(concurrency > 0) { "concurrency must be positive" }
    if (count <= 0) return emptyList()

    return coroutineScope {
        val indices = Channel<Int>(Channel.UNLIMITED)
        val finished = Channel<Pair<Int, T>>(concurrency)
        repeat(concurrency) {
            launch {
                for (index in indices) {
                    finished.send(index to transform(index))
                }
            }
        }
        launch {
            for (index in 0 until count) indices.send(index)
            indices.close()
        }

        val collected = ArrayList<Pair<Int, T>>(count)
        var completed = 0
        repeat(count) {
            collected += finished.receive()
            completed++
            onCompleted(completed)
        }
        collected.sortedBy { it.first }.map { it.second }
    }
}
