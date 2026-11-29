package com.revibe.local

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.revibe.data.AndroidLibraryStore
import com.revibe.model.MusicSourceId
import com.revibe.model.ScanReport
import com.revibe.model.Track
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Android local files through MediaStore. The OS owns the index, so scanning is
 * a catalog read rather than a filesystem walk, and stream URLs are content
 * URIs the media engine can open directly. Folder filters are stored as
 * informational roots; MediaStore itself only exposes the device music library.
 */
class AndroidLocalLibrary(
    private val context: Context,
    private val store: AndroidLibraryStore,
    private val io: CoroutineDispatcher,
) : LocalLibrary {

    override suspend fun folders(): List<String> = store.scanFolders()

    override suspend fun addFolder(path: String) {
        store.addScanFolder(path)
    }

    override suspend fun removeFolder(path: String) {
        store.removeScanFolder(path)
    }

    override suspend fun tracks(): List<Track> = store.localTracks()

    override suspend fun scan(onProgress: (scanned: Int, total: Int) -> Unit): ScanReport = withContext(io) {
        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.IS_MUSIC,
        )
        val found = mutableListOf<Track>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                columns,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 30000",
                null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val yearIndex = cursor.columnIndexOrNull(MediaStore.Audio.Media.YEAR)
                val trackIndex = cursor.columnIndexOrNull(MediaStore.Audio.Media.TRACK)
                onProgress(0, cursor.count)
                var scanned = 0
                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(idIndex)
                    val albumId = cursor.getLong(albumIdIndex)
                    val artwork = ContentUris.withAppendedId(UriConstants.albumArt, albumId).toString()
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId)
                    found += Track(
                        id = "local:$mediaId",
                        title = cursor.getString(titleIndex)?.takeIf { it.isNotBlank() } ?: "Untitled",
                        artist = cursor.getString(artistIndex)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                            ?: "Unknown artist",
                        album = cursor.getString(albumIndex)?.takeIf { it.isNotBlank() } ?: "Unknown album",
                        durationMs = cursor.getLong(durationIndex),
                        artworkUrl = artwork,
                        streamUrl = uri.toString(),
                        source = MusicSourceId.LOCAL,
                        albumId = "local-album:$albumId",
                        year = yearIndex?.let { cursor.getInt(it).takeIf { value -> value > 0 } },
                        trackNumber = trackIndex?.let { cursor.getInt(it).takeIf { value -> value > 0 } },
                        localPath = uri.toString(),
                    )
                    scanned++
                    if (scanned % 25 == 0) onProgress(scanned, cursor.count)
                }
                onProgress(scanned, cursor.count)
            }
        }

        val existing = store.localFileState()
        val incoming = found.associate { (it.localPath ?: it.id) to System.currentTimeMillis() }
        val removed = existing.keys - incoming.keys
        store.upsertLocalTracks(found, incoming)
        if (removed.isNotEmpty()) store.removeLocalTracks(removed.toList())
        ScanReport(
            added = found.count { (it.localPath ?: it.id) !in existing },
            updated = found.size - found.count { (it.localPath ?: it.id) !in existing },
            removed = removed.size,
            skipped = 0,
        )
    }

    private fun android.database.Cursor.columnIndexOrNull(name: String): Int? =
        getColumnIndex(name).takeIf { it >= 0 }

    private object UriConstants {
        val albumArt: android.net.Uri = android.net.Uri.parse("content://media/external/audio/albumart")
    }
}
