package com.revibe.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.revibe.imports.HistoryImportRow
import com.revibe.imports.ImportBatchRecord
import com.revibe.imports.ImportHistoryItem
import com.revibe.imports.ImportStore
import com.revibe.imports.ImportedPlaylistResult
import com.revibe.imports.SavedMatch
import com.revibe.imports.SearchImportRow
import com.revibe.imports.UndoImportResult
import com.revibe.library.LibraryStore
import com.revibe.library.RecommendationCacheRow
import com.revibe.model.Album
import com.revibe.model.AlbumAffinity
import com.revibe.model.Artist
import com.revibe.model.ArtistAffinity
import com.revibe.model.CachedLyrics
import com.revibe.model.GenreAffinity
import com.revibe.model.MusicSourceId
import com.revibe.model.PlayedPlaylist
import com.revibe.model.PlayedTrack
import com.revibe.model.Playlist
import com.revibe.model.PlaylistTrackEntry
import com.revibe.model.Track
import com.revibe.model.UserActivitySnapshot
import com.revibe.sync.ImportProvenance
import com.revibe.sync.PendingChange
import com.revibe.sync.SearchEntry
import com.revibe.sync.SyncEntityType
import com.revibe.sync.SyncOperation
import com.revibe.sync.SyncStore
import com.revibe.sync.SyncTombstone
import com.revibe.sync.SyncedAlbum
import com.revibe.sync.SyncedFollow
import com.revibe.sync.SyncedHistory
import com.revibe.sync.SyncedImportBatch
import com.revibe.sync.SyncedLike
import com.revibe.sync.SyncedPlaylist
import com.revibe.sync.SyncedPreferences
import com.revibe.sync.SyncedSearch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Android persistence. Same tables, columns and semantics as the desktop
 * [JdbcLibraryStore] (see docs/DATABASE_SCHEMA.md), implemented with Android's
 * bundled SQLite instead of JDBC. Repositories, sync and the recommendation
 * cache are shared code and never learn which backend is underneath.
 *
 * A fresh Android install starts on the current schema, so the desktop's
 * migration ladder is intentionally absent here.
 */
class AndroidLibraryStore(
    context: Context,
    private val io: CoroutineDispatcher,
) : LibraryStore, SyncStore, ImportStore {

    private val mutex = Mutex()
    private val helper = Helper(context.applicationContext)

    private suspend fun <T> withDb(block: (SQLiteDatabase) -> T): T = mutex.withLock {
        withContext(io) {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                block(db).also { db.setTransactionSuccessful() }
            } finally {
                db.endTransaction()
            }
        }
    }

    // ------------------------------------------------------------------ tracks

    private fun SQLiteDatabase.putTrack(track: Track) {
        val values = ContentValues().apply {
            put("id", track.id)
            put("title", track.title)
            put("artist", track.artist)
            put("album", track.album)
            put("duration_ms", track.durationMs)
            put("artwork_url", track.artworkUrl)
            put("stream_url", track.streamUrl)
            put("source", track.source.name)
            put("artist_id", track.artistId)
            put("album_id", track.albumId)
            put("year", track.year)
            put("track_number", track.trackNumber)
            put("genre", track.genre)
            put("explicit", if (track.explicit) 1 else 0)
            put("local_path", track.localPath)
        }
        // Keep previously cached artwork/stream when the new payload has none.
        val existing = rawQuery("SELECT artwork_url, stream_url FROM tracks WHERE id = ?", arrayOf(track.id))
            .use { if (it.moveToFirst()) it.getString(0) to it.getString(1) else null to null }
        if (track.artworkUrl == null) existing.first?.let { values.put("artwork_url", it) }
        if (track.streamUrl == null) existing.second?.let { values.put("stream_url", it) }
        insertWithOnConflict("tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun Cursor.toTrack(): Track = Track(
        id = getString(getColumnIndexOrThrow("id")),
        title = getString(getColumnIndexOrThrow("title")),
        artist = getString(getColumnIndexOrThrow("artist")),
        album = getString(getColumnIndexOrThrow("album")),
        durationMs = getLong(getColumnIndexOrThrow("duration_ms")),
        artworkUrl = getString(getColumnIndexOrThrow("artwork_url")),
        streamUrl = getString(getColumnIndexOrThrow("stream_url")),
        source = runCatching {
            MusicSourceId.valueOf(getString(getColumnIndexOrThrow("source")))
        }.getOrDefault(MusicSourceId.YOUTUBE_MUSIC),
        artistId = getString(getColumnIndexOrThrow("artist_id")),
        albumId = getString(getColumnIndexOrThrow("album_id")),
        year = getIntOrNull("year"),
        trackNumber = getIntOrNull("track_number"),
        genre = getString(getColumnIndexOrThrow("genre")),
        explicit = getInt(getColumnIndexOrThrow("explicit")) == 1,
        localPath = getString(getColumnIndexOrThrow("local_path")),
    )

    private fun Cursor.getIntOrNull(column: String): Int? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getInt(index)
    }

    private fun Cursor.getLongOrNull(column: String): Long? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getLong(index)
    }

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getString(index)
    }

    private fun Cursor.tracks(): List<Track> = buildList { while (moveToNext()) add(toTrack()) }

    override suspend fun likedTracks(): List<Track> = withDb { db ->
        db.rawQuery(
            "SELECT t.* FROM tracks t JOIN liked_tracks l ON l.track_id = t.id ORDER BY l.added_at DESC",
            null,
        ).use { it.tracks() }
    }

    override suspend fun likedIds(): Set<String> = withDb { db ->
        db.rawQuery("SELECT track_id FROM liked_tracks", null).use { rows ->
            buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
        }
    }

    override suspend fun addLikedTrack(track: Track) = withDb { db ->
        db.putTrack(track)
        val values = ContentValues().apply {
            put("track_id", track.id)
            put("added_at", System.currentTimeMillis())
            putNull("source_platform")
            putNull("source_import_id")
            putNull("imported_at")
            putNull("original_source_identifier")
        }
        db.insertWithOnConflict("liked_tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        db.enqueue(SyncEntityType.LIKED_SONG, track.id)
    }

    override suspend fun removeLikedTrack(trackId: String) = withDb { db ->
        db.delete("liked_tracks", "track_id = ?", arrayOf(trackId))
        db.enqueue(SyncEntityType.LIKED_SONG, trackId, delete = true)
    }

    override suspend fun likedAlbums(): List<Album> = withDb { db ->
        db.rawQuery("SELECT * FROM liked_albums ORDER BY added_at DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(
                        Album(
                            id = rows.getString(rows.getColumnIndexOrThrow("id")),
                            title = rows.getString(rows.getColumnIndexOrThrow("title")),
                            artist = rows.getString(rows.getColumnIndexOrThrow("artist")),
                            artworkUrl = rows.getStringOrNull("artwork_url"),
                            year = rows.getIntOrNull("year"),
                            trackCount = rows.getInt(rows.getColumnIndexOrThrow("track_count")),
                            genre = rows.getStringOrNull("genre"),
                            artistId = rows.getStringOrNull("artist_id"),
                        ),
                    )
                }
            }
        }
    }

    private fun SQLiteDatabase.putAlbum(album: Album, addedAt: Long, provenance: ImportProvenance? = null) {
        val values = ContentValues().apply {
            put("id", album.id)
            put("title", album.title)
            put("artist", album.artist)
            put("artwork_url", album.artworkUrl)
            put("year", album.year)
            put("track_count", album.trackCount)
            put("genre", album.genre)
            put("artist_id", album.artistId)
            put("added_at", addedAt)
            put("source_platform", provenance?.sourcePlatform)
            put("source_import_id", provenance?.sourceImportId)
            put("imported_at", provenance?.importedAt)
            put("original_source_identifier", provenance?.originalSourceIdentifier)
        }
        insertWithOnConflict("liked_albums", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override suspend fun addLikedAlbum(album: Album) = withDb { db ->
        db.putAlbum(album, System.currentTimeMillis())
        db.enqueue(SyncEntityType.LIKED_ALBUM, album.id)
    }

    override suspend fun removeLikedAlbum(albumId: String) = withDb { db ->
        db.delete("liked_albums", "id = ?", arrayOf(albumId))
        db.enqueue(SyncEntityType.LIKED_ALBUM, albumId, delete = true)
    }

    override suspend fun followedArtists(): List<Artist> = withDb { db ->
        db.rawQuery("SELECT * FROM followed_artists ORDER BY added_at DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(
                        Artist(
                            id = rows.getString(rows.getColumnIndexOrThrow("id")),
                            name = rows.getString(rows.getColumnIndexOrThrow("name")),
                            imageUrl = rows.getStringOrNull("image_url"),
                            genre = rows.getStringOrNull("genre"),
                        ),
                    )
                }
            }
        }
    }

    private fun SQLiteDatabase.putArtist(artist: Artist, addedAt: Long, provenance: ImportProvenance? = null) {
        val values = ContentValues().apply {
            put("id", artist.id)
            put("name", artist.name)
            put("image_url", artist.imageUrl)
            put("genre", artist.genre)
            put("added_at", addedAt)
            put("source_platform", provenance?.sourcePlatform)
            put("source_import_id", provenance?.sourceImportId)
            put("imported_at", provenance?.importedAt)
            put("original_source_identifier", provenance?.originalSourceIdentifier)
        }
        insertWithOnConflict("followed_artists", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override suspend fun addFollowedArtist(artist: Artist) = withDb { db ->
        db.putArtist(artist, System.currentTimeMillis())
        db.enqueue(SyncEntityType.FOLLOWED_ARTIST, artist.id)
    }

    override suspend fun removeFollowedArtist(artistId: String) = withDb { db ->
        db.delete("followed_artists", "id = ?", arrayOf(artistId))
        db.enqueue(SyncEntityType.FOLLOWED_ARTIST, artistId, delete = true)
    }

    // --------------------------------------------------------------- playlists

    private fun Cursor.toPlaylist(): Playlist = Playlist(
        id = getString(getColumnIndexOrThrow("id")),
        name = getString(getColumnIndexOrThrow("name")),
        description = getString(getColumnIndexOrThrow("description")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        trackCount = runCatching { getInt(getColumnIndexOrThrow("track_count")) }.getOrDefault(0),
        artworkUrl = runCatching { getStringOrNull("artwork") }.getOrNull(),
        coverUrl = runCatching { getStringOrNull("cover_url") }.getOrNull(),
        sourcePlatform = runCatching { getStringOrNull("source_platform") }.getOrNull(),
    )

    override suspend fun playlists(): List<Playlist> = withDb { db ->
        db.rawQuery(
            """
            SELECT p.*, (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count,
                   COALESCE(NULLIF(p.cover_url, ''),
                       (SELECT t.artwork_url FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                        WHERE pt.playlist_id = p.id AND t.artwork_url IS NOT NULL AND t.artwork_url <> ''
                        ORDER BY pt.position LIMIT 1)) AS artwork,
                   (SELECT ir.source_platform FROM import_records ir
                    WHERE ir.entity_type = 'playlist' AND ir.local_id = p.id
                    ORDER BY ir.imported_at DESC LIMIT 1) AS source_platform
            FROM playlists p ORDER BY p.updated_at DESC
            """.trimIndent(),
            null,
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.toPlaylist()) } }
    }

    override suspend fun playlist(playlistId: String): Playlist? = withDb { db ->
        db.rawQuery(
            """
            SELECT p.*, (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count,
                   COALESCE(NULLIF(p.cover_url, ''),
                       (SELECT t.artwork_url FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                        WHERE pt.playlist_id = p.id AND t.artwork_url IS NOT NULL AND t.artwork_url <> ''
                        ORDER BY pt.position LIMIT 1)) AS artwork,
                   (SELECT ir.source_platform FROM import_records ir
                    WHERE ir.entity_type = 'playlist' AND ir.local_id = p.id
                    ORDER BY ir.imported_at DESC LIMIT 1) AS source_platform
            FROM playlists p WHERE p.id = ?
            """.trimIndent(),
            arrayOf(playlistId),
        ).use { if (it.moveToFirst()) it.toPlaylist() else null }
    }

    override suspend fun createPlaylist(name: String): Playlist = withDb { db ->
        val now = System.currentTimeMillis()
        val playlist = Playlist(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { "New playlist" },
            createdAt = now,
        )
        val values = ContentValues().apply {
            put("id", playlist.id)
            put("name", playlist.name)
            put("description", "")
            put("created_at", now)
            put("updated_at", now)
        }
        db.insert("playlists", null, values)
        db.enqueue(SyncEntityType.PLAYLIST, playlist.id)
        playlist
    }

    override suspend fun renamePlaylist(playlistId: String, name: String) = withDb { db ->
        db.update(
            "playlists",
            ContentValues().apply {
                put("name", name.trim().ifEmpty { "Untitled playlist" })
                put("updated_at", System.currentTimeMillis())
            },
            "id = ?",
            arrayOf(playlistId),
        )
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
    }

    override suspend fun setPlaylistDescription(playlistId: String, description: String) = withDb { db ->
        db.update(
            "playlists",
            ContentValues().apply {
                put("description", description)
                put("updated_at", System.currentTimeMillis())
            },
            "id = ?",
            arrayOf(playlistId),
        )
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
    }

    override suspend fun setPlaylistCover(playlistId: String, coverUrl: String?) = withDb { db ->
        db.update(
            "playlists",
            ContentValues().apply {
                put("cover_url", coverUrl)
                put("updated_at", System.currentTimeMillis())
            },
            "id = ?",
            arrayOf(playlistId),
        )
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
    }

    override suspend fun deletePlaylist(playlistId: String) = withDb { db ->
        db.delete("playlists", "id = ?", arrayOf(playlistId))
        db.delete("playlist_tracks", "playlist_id = ?", arrayOf(playlistId))
        db.delete("playlist_plays", "playlist_id = ?", arrayOf(playlistId))
        db.enqueue(SyncEntityType.PLAYLIST, playlistId, delete = true)
    }

    override suspend fun playlistTracks(playlistId: String): List<Track> = withDb { db ->
        db.rawQuery(
            """
            SELECT t.* FROM tracks t JOIN playlist_tracks pt ON pt.track_id = t.id
            WHERE pt.playlist_id = ? ORDER BY pt.position ASC, pt.added_at ASC
            """.trimIndent(),
            arrayOf(playlistId),
        ).use { it.tracks() }
    }

    override suspend fun playlistTrackEntries(playlistId: String): List<PlaylistTrackEntry> = withDb { db ->
        db.rawQuery(
            """
            SELECT t.*, pt.entry_id AS entry_id, pt.added_at AS entry_added_at, pt.position AS entry_position,
                   pt.source_platform AS entry_source_platform, pt.source_import_id AS entry_source_import_id,
                   pt.imported_at AS entry_imported_at
            FROM tracks t JOIN playlist_tracks pt ON pt.track_id = t.id
            WHERE pt.playlist_id = ? ORDER BY pt.position ASC, pt.added_at ASC
            """.trimIndent(),
            arrayOf(playlistId),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val track = rows.toTrack()
                    add(
                        PlaylistTrackEntry(
                            track = track,
                            addedAt = rows.getLong(rows.getColumnIndexOrThrow("entry_added_at")),
                            entryId = rows.getString(rows.getColumnIndexOrThrow("entry_id")),
                            position = rows.getInt(rows.getColumnIndexOrThrow("entry_position")),
                            sourcePlatform = rows.getStringOrNull("entry_source_platform"),
                            sourceImportId = rows.getStringOrNull("entry_source_import_id"),
                            importedAt = rows.getLongOrNull("entry_imported_at"),
                        ),
                    )
                }
            }
        }
    }

    override suspend fun addToPlaylist(playlistId: String, track: Track): Boolean = withDb { db ->
        val exists = db.rawQuery(
            "SELECT 1 FROM playlist_tracks WHERE playlist_id = ? AND track_id = ? LIMIT 1",
            arrayOf(playlistId, track.id),
        ).use { it.moveToFirst() }
        if (exists) return@withDb false
        db.putTrack(track)
        val position = db.rawQuery(
            "SELECT COALESCE(MAX(position), 0) + 1 FROM playlist_tracks WHERE playlist_id = ?",
            arrayOf(playlistId),
        ).use { if (it.moveToFirst()) it.getInt(0) else 1 }
        val values = ContentValues().apply {
            put("entry_id", UUID.randomUUID().toString())
            put("playlist_id", playlistId)
            put("track_id", track.id)
            put("position", position)
            put("added_at", System.currentTimeMillis())
        }
        db.insert("playlist_tracks", null, values)
        db.touchPlaylist(playlistId)
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
        true
    }

    override suspend fun removeFromPlaylist(playlistId: String, trackId: String) = withDb { db ->
        db.delete("playlist_tracks", "playlist_id = ? AND track_id = ?", arrayOf(playlistId, trackId))
        db.touchPlaylist(playlistId)
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
    }

    override suspend fun removePlaylistEntry(playlistId: String, entryId: String) = withDb { db ->
        db.delete("playlist_tracks", "playlist_id = ? AND entry_id = ?", arrayOf(playlistId, entryId))
        db.touchPlaylist(playlistId)
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
    }

    override suspend fun movePlaylistTrack(playlistId: String, fromIndex: Int, toIndex: Int) = withDb { db ->
        val ids = db.rawQuery(
            "SELECT entry_id FROM playlist_tracks WHERE playlist_id = ? ORDER BY position ASC, added_at ASC",
            arrayOf(playlistId),
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
        if (fromIndex !in ids.indices || toIndex !in ids.indices) return@withDb
        val reordered = ids.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        reordered.forEachIndexed { index, entryId ->
            db.update(
                "playlist_tracks",
                ContentValues().apply { put("position", index + 1) },
                "entry_id = ?",
                arrayOf(entryId),
            )
        }
        db.touchPlaylist(playlistId)
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
    }

    private fun SQLiteDatabase.touchPlaylist(playlistId: String) {
        update(
            "playlists",
            ContentValues().apply { put("updated_at", System.currentTimeMillis()) },
            "id = ?",
            arrayOf(playlistId),
        )
    }

    override suspend fun recordPlaylistPlay(playlistId: String) = withDb { db ->
        db.insertWithOnConflict(
            "playlist_plays",
            null,
            ContentValues().apply {
                put("playlist_id", playlistId)
                put("played_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        Unit
    }

    override suspend fun recentlyPlayedPlaylists(limit: Int): List<PlayedPlaylist> = withDb { db ->
        db.rawQuery(
            """
            SELECT p.*, pp.played_at AS played_at,
                   (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count,
                   COALESCE(NULLIF(p.cover_url, ''),
                       (SELECT t.artwork_url FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                        WHERE pt.playlist_id = p.id AND t.artwork_url IS NOT NULL LIMIT 1)) AS artwork,
                   (SELECT ir.source_platform FROM import_records ir
                    WHERE ir.entity_type = 'playlist' AND ir.local_id = p.id
                    ORDER BY ir.imported_at DESC LIMIT 1) AS source_platform
            FROM playlists p JOIN playlist_plays pp ON pp.playlist_id = p.id
            ORDER BY pp.played_at DESC LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(
                        PlayedPlaylist(
                            playlist = rows.toPlaylist(),
                            artworkUrl = rows.getStringOrNull("artwork"),
                            playedAt = rows.getLong(rows.getColumnIndexOrThrow("played_at")),
                        ),
                    )
                }
            }
        }
    }

    override suspend fun clearPlaylistPlay(playlistId: String) = withDb { db ->
        db.delete("playlist_plays", "playlist_id = ?", arrayOf(playlistId))
        Unit
    }

    // ----------------------------------------------------------------- history

    private fun SQLiteDatabase.insertHistory(track: Track, playedMs: Long, completed: Boolean, skipped: Boolean) {
        putTrack(track)
        val syncId = UUID.randomUUID().toString()
        insert(
            "history",
            null,
            ContentValues().apply {
                put("track_id", track.id)
                put("played_at", System.currentTimeMillis())
                put("played_ms", playedMs.coerceAtLeast(0))
                put("completed", if (completed) 1 else 0)
                put("skipped", if (skipped) 1 else 0)
                put("sync_id", syncId)
            },
        )
        delete(
            "history",
            "source_import_id IS NULL AND id NOT IN (SELECT id FROM history WHERE source_import_id IS NULL ORDER BY played_at DESC LIMIT 5000)",
            null,
        )
        enqueue(SyncEntityType.HISTORY, syncId)
    }

    override suspend fun recordPlay(track: Track) = withDb { it.insertHistory(track, 0, completed = false, skipped = false) }

    override suspend fun recordSkip(track: Track, playedMs: Long) =
        withDb { it.insertHistory(track, playedMs, completed = false, skipped = true) }

    override suspend fun recordCompletion(track: Track, playedMs: Long) =
        withDb { it.insertHistory(track, playedMs, completed = true, skipped = false) }

    override suspend fun skippedTrackIds(limit: Int): List<String> = withDb { db ->
        db.rawQuery(
            """
            SELECT track_id FROM history WHERE skipped = 1 AND played_at >= ?
            GROUP BY track_id ORDER BY MAX(played_at) DESC LIMIT ?
            """.trimIndent(),
            arrayOf((System.currentTimeMillis() - 14L * 24 * 60 * 60 * 1000).toString(), limit.toString()),
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
    }

    override suspend fun recentlyPlayed(limit: Int): List<Track> = withDb { db ->
        db.rawQuery(
            """
            SELECT t.* FROM tracks t JOIN (
                SELECT track_id, MAX(played_at) AS last_played FROM history
                GROUP BY track_id ORDER BY last_played DESC LIMIT ?
            ) recent ON recent.track_id = t.id ORDER BY recent.last_played DESC
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { it.tracks() }
    }

    override suspend fun recentlyPlayedIds(limit: Int): List<String> = withDb { db ->
        db.rawQuery(
            "SELECT track_id FROM history GROUP BY track_id ORDER BY MAX(played_at) DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
    }

    override suspend fun recentHistory(limit: Int): List<PlayedTrack> = withDb { db ->
        db.rawQuery(
            """
            SELECT t.*, recent.last_played AS last_played FROM tracks t JOIN (
                SELECT track_id, MAX(played_at) AS last_played FROM history
                GROUP BY track_id ORDER BY last_played DESC LIMIT ?
            ) recent ON recent.track_id = t.id ORDER BY recent.last_played DESC
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(PlayedTrack(rows.toTrack(), rows.getLong(rows.getColumnIndexOrThrow("last_played"))))
                }
            }
        }
    }

    override suspend fun removeTrackHistory(trackId: String) = withDb { db ->
        val syncIds = db.rawQuery(
            "SELECT sync_id FROM history WHERE track_id = ? AND sync_id IS NOT NULL",
            arrayOf(trackId),
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
        db.delete("history", "track_id = ?", arrayOf(trackId))
        syncIds.forEach { db.enqueue(SyncEntityType.HISTORY, it, delete = true) }
        Unit
    }

    override suspend fun removeAlbumHistory(albumId: String) = withDb { db ->
        val syncIds = db.rawQuery(
            """
            SELECT h.sync_id FROM history h
            JOIN tracks t ON t.id = h.track_id
            WHERE t.album_id = ? AND h.sync_id IS NOT NULL
            """.trimIndent(),
            arrayOf(albumId),
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
        db.delete(
            "history",
            "track_id IN (SELECT id FROM tracks WHERE album_id = ?)",
            arrayOf(albumId),
        )
        syncIds.forEach { db.enqueue(SyncEntityType.HISTORY, it, delete = true) }
        Unit
    }

    override suspend fun userActivity(): UserActivitySnapshot = withDb { db ->
        fun count(sql: String): Int = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

        var distinctArtists = 0
        var distinctGenres = 0
        var oldestPlay = 0L
        var newestPlay = 0L
        db.rawQuery(
            """
            SELECT COUNT(DISTINCT t.artist) AS artists,
                   COUNT(DISTINCT NULLIF(TRIM(t.genre), '')) AS genres,
                   COALESCE(MIN(h.played_at), 0) AS oldest,
                   COALESCE(MAX(h.played_at), 0) AS newest
            FROM history h JOIN tracks t ON t.id = h.track_id
            """.trimIndent(),
            null,
        ).use { rows ->
            if (rows.moveToFirst()) {
                distinctArtists = rows.getInt(0)
                distinctGenres = rows.getInt(1)
                oldestPlay = rows.getLong(2)
                newestPlay = rows.getLong(3)
            }
        }

        val topArtists = db.rawQuery(
            """
            SELECT t.artist, COUNT(*) AS plays, MAX(NULLIF(t.artist_id, '')) AS artist_id
            FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE TRIM(t.artist) <> '' GROUP BY LOWER(t.artist) ORDER BY plays DESC, t.artist ASC LIMIT 5
            """.trimIndent(),
            null,
        ).use { rows ->
            buildList { while (rows.moveToNext()) add(ArtistAffinity(rows.getString(0), rows.getInt(1), rows.getStringOrNull("artist_id"))) }
        }

        val topAlbums = db.rawQuery(
            """
            SELECT t.album_id, t.album, t.artist, COUNT(*) AS plays, MAX(NULLIF(t.artist_id, '')) AS artist_id
            FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE t.source = 'YOUTUBE_MUSIC' AND t.album_id IS NOT NULL AND TRIM(t.album_id) <> ''
            GROUP BY t.album_id ORDER BY plays DESC, t.album ASC LIMIT 5
            """.trimIndent(),
            null,
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(
                        AlbumAffinity(
                            albumId = rows.getString(0),
                            title = rows.getString(1),
                            artist = rows.getString(2),
                            plays = rows.getInt(3),
                            artistId = rows.getStringOrNull("artist_id"),
                        ),
                    )
                }
            }
        }

        val topGenres = db.rawQuery(
            """
            SELECT t.genre, COUNT(*) AS plays FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE t.genre IS NOT NULL AND TRIM(t.genre) <> ''
            GROUP BY LOWER(t.genre) ORDER BY plays DESC, t.genre ASC LIMIT 5
            """.trimIndent(),
            null,
        ).use { rows -> buildList { while (rows.moveToNext()) add(GenreAffinity(rows.getString(0), rows.getInt(1))) } }

        val now = System.currentTimeMillis()
        val day = 86_400_000L
        UserActivitySnapshot(
            playCount = count("SELECT COUNT(*) FROM history"),
            nativePlayCount = count("SELECT COUNT(*) FROM history WHERE source_import_id IS NULL"),
            importedPlayCount = count("SELECT COUNT(*) FROM history WHERE source_import_id IS NOT NULL"),
            importedLikedCount = count("SELECT COUNT(*) FROM liked_tracks WHERE source_import_id IS NOT NULL"),
            importedPlaylistCount = count("SELECT COUNT(*) FROM playlists WHERE source_import_id IS NOT NULL"),
            completionCount = count("SELECT COUNT(*) FROM history WHERE completed = 1"),
            skipCount = count("SELECT COUNT(*) FROM history WHERE skipped = 1"),
            distinctArtists = distinctArtists,
            distinctGenres = distinctGenres,
            likedTrackCount = count("SELECT COUNT(*) FROM liked_tracks"),
            likedAlbumCount = count("SELECT COUNT(*) FROM liked_albums"),
            followedArtistCount = count("SELECT COUNT(*) FROM followed_artists"),
            playlistCount = count("SELECT COUNT(*) FROM playlists"),
            localTrackCount = count("SELECT COUNT(*) FROM tracks WHERE source = 'LOCAL'"),
            historySpanDays = if (oldestPlay > 0 && newestPlay >= oldestPlay) ((newestPlay - oldestPlay) / day).toInt() else 0,
            daysSinceLastPlay = if (newestPlay > 0) ((now - newestPlay) / day).toInt() else null,
            topArtists = topArtists,
            topAlbums = topAlbums,
            topGenres = topGenres,
        )
    }

    // ------------------------------------------------------------------ search

    override suspend fun searchHistory(limit: Int): List<SearchEntry> = withDb { db ->
        db.rawQuery(
            "SELECT id, query, searched_at FROM search_history ORDER BY searched_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) add(SearchEntry(rows.getString(0), rows.getString(1), rows.getLong(2)))
            }
        }
    }

    override suspend fun recordSearch(query: String): SearchEntry = withDb { db ->
        val trimmed = query.trim()
        val key = trimmed.lowercase()
        val now = System.currentTimeMillis()
        val existing = db.rawQuery("SELECT id FROM search_history WHERE query_key = ?", arrayOf(key))
            .use { if (it.moveToFirst()) it.getString(0) else null }
        val id = existing ?: UUID.randomUUID().toString()
        db.insertWithOnConflict(
            "search_history",
            null,
            ContentValues().apply {
                put("id", id)
                put("query_key", key)
                put("query", trimmed)
                put("searched_at", now)
                put("updated_at", now)
                putNull("source_platform")
                putNull("source_import_id")
                putNull("source_event_id")
                putNull("imported_at")
                putNull("source_result_uris")
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        db.delete(
            "search_history",
            "source_import_id IS NULL AND id NOT IN (SELECT id FROM search_history WHERE source_import_id IS NULL ORDER BY searched_at DESC LIMIT 50)",
            null,
        )
        db.enqueue(SyncEntityType.SEARCH_HISTORY, id)
        SearchEntry(id, trimmed, now)
    }

    // ------------------------------------------------------------------ lyrics

    override suspend fun cachedLyrics(trackId: String): CachedLyrics? = withDb { db ->
        db.rawQuery("SELECT plain, synced, source FROM lyrics_cache WHERE track_id = ?", arrayOf(trackId))
            .use { if (it.moveToFirst()) CachedLyrics(it.getString(0), it.getString(1), it.getString(2)) else null }
    }

    override suspend fun putLyrics(trackId: String, plain: String?, synced: String?, source: String) = withDb { db ->
        db.insertWithOnConflict(
            "lyrics_cache",
            null,
            ContentValues().apply {
                put("track_id", trackId)
                put("plain", plain)
                put("synced", synced)
                put("source", source)
                put("fetched_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        Unit
    }

    // ------------------------------------------------------------------ settings

    override suspend fun recommendationCache(): RecommendationCacheRow? = withDb { db ->
        db.rawQuery("SELECT refreshed_at, payload FROM recommendation_cache WHERE id = 1", null).use {
            if (it.moveToFirst()) RecommendationCacheRow(it.getLong(0), it.getString(1)) else null
        }
    }

    override suspend fun saveRecommendationCache(row: RecommendationCacheRow) = withDb { db ->
        db.insertWithOnConflict(
            "recommendation_cache",
            null,
            ContentValues().apply {
                put("id", 1)
                put("refreshed_at", row.refreshedAt)
                put("payload", row.payload)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        Unit
    }

    override suspend fun getSetting(key: String): String? = withDb { db ->
        db.rawQuery("SELECT value FROM settings WHERE key = ?", arrayOf(key))
            .use { if (it.moveToFirst()) it.getString(0) else null }
    }

    override suspend fun getSettings(keys: List<String>): Map<String, String?> = withDb { db ->
        if (keys.isEmpty()) return@withDb emptyMap()
        val placeholders = keys.joinToString(",") { "?" }
        val values = mutableMapOf<String, String?>()
        db.rawQuery("SELECT key, value FROM settings WHERE key IN ($placeholders)", keys.toTypedArray())
            .use { rows ->
                while (rows.moveToNext()) values[rows.getString(0)] = rows.getString(1)
            }
        keys.associateWith { values[it] }
    }

    override suspend fun setSetting(key: String, value: String) = withDb { db ->
        db.insertWithOnConflict(
            "settings",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        if (key in SYNCED_SETTINGS) {
            db.putSyncValue("preferences_set", "1")
            db.enqueue(SyncEntityType.PREFERENCES, PREFERENCES_ID)
        }
        Unit
    }

    override suspend fun scanFolders(): List<String> = withDb { db ->
        db.rawQuery("SELECT path FROM scan_folders ORDER BY added_at ASC", null).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getString(0)) }
        }
    }

    override suspend fun addScanFolder(path: String) = withDb { db ->
        db.insertWithOnConflict(
            "scan_folders",
            null,
            ContentValues().apply {
                put("path", path)
                put("added_at", System.currentTimeMillis())
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        Unit
    }

    override suspend fun removeScanFolder(path: String) = withDb { db ->
        db.delete("scan_folders", "path = ?", arrayOf(path))
        Unit
    }

    override suspend fun localTracks(): List<Track> = withDb { db ->
        db.rawQuery("SELECT * FROM tracks WHERE source = 'LOCAL' ORDER BY title ASC", null).use { it.tracks() }
    }

    override suspend fun localFileState(): Map<String, Long> = withDb { db ->
        db.rawQuery("SELECT path, mtime FROM local_files", null).use { rows ->
            buildMap { while (rows.moveToNext()) put(rows.getString(0), rows.getLong(1)) }
        }
    }

    override suspend fun upsertLocalTracks(tracks: List<Track>, mtimes: Map<String, Long>) = withDb { db ->
        tracks.forEach { track ->
            db.putTrack(track)
            track.localPath?.let { path ->
                db.insertWithOnConflict(
                    "local_files",
                    null,
                    ContentValues().apply {
                        put("path", path)
                        put("mtime", mtimes[path] ?: 0L)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
        }
        Unit
    }

    override suspend fun removeLocalTracks(paths: List<String>) = withDb { db ->
        paths.forEach { path ->
            db.delete("tracks", "local_path = ?", arrayOf(path))
            db.delete("local_files", "path = ?", arrayOf(path))
        }
        Unit
    }

    override suspend fun upsertTracks(tracks: List<Track>) = withDb { db ->
        tracks.forEach { db.putTrack(it) }
        Unit
    }

    override suspend fun tracksMissingDuration(limit: Int): List<Track> = withDb { db ->
        db.rawQuery(
            "SELECT * FROM tracks WHERE duration_ms <= 0 AND source = ? ORDER BY rowid LIMIT ?",
            arrayOf(MusicSourceId.YOUTUBE_MUSIC.name, limit.toString()),
        ).use { it.tracks() }
    }

    // ---------------------------------------------------------------- import

    override suspend fun importBatchExists(sourcePlatform: String, fingerprint: String): Boolean = withDb { db ->
        db.rawQuery(
            "SELECT 1 FROM import_batches WHERE source_platform = ? AND fingerprint = ? LIMIT 1",
            arrayOf(sourcePlatform, fingerprint),
        ).use { it.moveToFirst() }
    }

    override suspend fun importBatchId(sourcePlatform: String, fingerprint: String): String? = withDb { db ->
        db.rawQuery(
            "SELECT id FROM import_batches WHERE source_platform = ? AND fingerprint = ?",
            arrayOf(sourcePlatform, fingerprint),
        ).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    override suspend fun savedMatches(sourcePlatform: String, keys: List<String>): Map<String, SavedMatch> =
        withDb { db ->
            val result = mutableMapOf<String, SavedMatch>()
            keys.distinct().chunked(400).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                db.rawQuery(
                    "SELECT * FROM spotify_matches WHERE source_platform = ? AND source_key IN ($placeholders)",
                    arrayOf(sourcePlatform, *chunk.toTypedArray()),
                ).use { rows ->
                    while (rows.moveToNext()) {
                        val saved =
                            SavedMatch(
                                sourceKey = rows.getString(rows.getColumnIndexOrThrow("source_key")),
                                track =
                                    Track(
                                        id = rows.getString(rows.getColumnIndexOrThrow("video_id")),
                                        title = rows.getString(rows.getColumnIndexOrThrow("title")),
                                        artist = rows.getString(rows.getColumnIndexOrThrow("artist")),
                                        album = rows.getString(rows.getColumnIndexOrThrow("album")),
                                        durationMs = rows.getLong(rows.getColumnIndexOrThrow("duration_ms")),
                                        artworkUrl = rows.getString(rows.getColumnIndexOrThrow("artwork_url")),
                                        source = MusicSourceId.YOUTUBE_MUSIC,
                                    ),
                                confidence = rows.getFloat(rows.getColumnIndexOrThrow("confidence")),
                                note = rows.getString(rows.getColumnIndexOrThrow("note")) ?: "",
                            )
                        result[saved.sourceKey] = saved
                    }
                }
            }
            result
        }

    override suspend fun saveMatches(sourcePlatform: String, matches: List<SavedMatch>) = withDb { db ->
        val now = System.currentTimeMillis()
        matches.forEach { match ->
            db.insertWithOnConflict(
                "spotify_matches",
                null,
                ContentValues().apply {
                    put("source_platform", sourcePlatform)
                    put("source_key", match.sourceKey)
                    put("video_id", match.track.id)
                    put("title", match.track.title)
                    put("artist", match.track.artist)
                    put("album", match.track.album)
                    put("duration_ms", match.track.durationMs)
                    put("artwork_url", match.track.artworkUrl)
                    put("confidence", match.confidence)
                    put("note", match.note)
                    put("updated_at", now)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
        Unit
    }

    override suspend fun recordImportBatch(batch: ImportBatchRecord) = withDb { db ->
        db.insertWithOnConflict(
            "import_batches",
            null,
            ContentValues().apply {
                put("id", batch.importId)
                put("source_platform", batch.sourcePlatform)
                put("fingerprint", batch.fingerprint)
                put("imported_at", batch.importedAt)
                put("summary", batch.summary)
                put("playlists_count", batch.playlists)
                put("tracks_count", batch.tracks)
                put("likes_count", batch.likes)
                put("albums_count", batch.albums)
                put("artists_count", batch.artists)
                put("history_count", batch.history)
                put("searches_count", batch.searches)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        db.enqueue(SyncEntityType.IMPORT_BATCH, batch.importId)
        Unit
    }

    override suspend fun importHistory(limit: Int): List<ImportHistoryItem> = withDb { db ->
        db.rawQuery("SELECT * FROM import_batches ORDER BY imported_at DESC LIMIT ?", arrayOf(limit.toString()))
            .use { rows ->
                buildList {
                    while (rows.moveToNext()) {
                        val deletedAt = rows.getLongOrNull("deleted_at")
                        add(
                            ImportHistoryItem(
                                batch = ImportBatchRecord(
                                    importId = rows.getString(rows.getColumnIndexOrThrow("id")),
                                    sourcePlatform = rows.getString(rows.getColumnIndexOrThrow("source_platform")),
                                    fingerprint = rows.getString(rows.getColumnIndexOrThrow("fingerprint")),
                                    importedAt = rows.getLong(rows.getColumnIndexOrThrow("imported_at")),
                                    summary = rows.getString(rows.getColumnIndexOrThrow("summary")),
                                    playlists = rows.getIntOrNull("playlists_count") ?: 0,
                                    tracks = rows.getIntOrNull("tracks_count") ?: 0,
                                    likes = rows.getIntOrNull("likes_count") ?: 0,
                                    albums = rows.getIntOrNull("albums_count") ?: 0,
                                    artists = rows.getIntOrNull("artists_count") ?: 0,
                                    history = rows.getIntOrNull("history_count") ?: 0,
                                    searches = rows.getIntOrNull("searches_count") ?: 0,
                                ),
                                canUndo = deletedAt == null,
                                undone = deletedAt != null,
                            ),
                        )
                    }
                }
            }
    }

    private fun SQLiteDatabase.importRecord(
        platform: String,
        sourceId: String,
        entity: String,
    ): String? = rawQuery(
        "SELECT local_id FROM import_records WHERE source_platform = ? AND source_id = ? AND entity_type = ?",
        arrayOf(platform, sourceId, entity),
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun SQLiteDatabase.putImportRecord(
        platform: String,
        sourceId: String,
        entity: String,
        localId: String,
        importId: String,
        originalUri: String? = null,
    ) {
        insertWithOnConflict(
            "import_records",
            null,
            ContentValues().apply {
                put("source_platform", platform)
                put("source_id", sourceId)
                put("entity_type", entity)
                put("local_id", localId)
                put("import_id", importId)
                put("imported_at", System.currentTimeMillis())
                put("original_uri", originalUri)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    override suspend fun createImportedPlaylist(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        name: String,
        description: String,
        tracks: List<Track>,
    ): ImportedPlaylistResult = withDb { db ->
        val existing = db.importRecord(sourcePlatform, sourceId, "playlist")
        // A deleted playlist leaves its import record behind. If the playlist
        // is gone, clear the stale records and build it again.
        val existingStillExists = existing != null &&
            db.rawQuery("SELECT 1 FROM playlists WHERE id = ?", arrayOf(existing)).use { it.moveToFirst() }
        if (existing != null && existingStillExists) {
            return@withDb ImportedPlaylistResult(existing, alreadyImported = true, tracksAdded = 0, duplicatesSkipped = 0)
        }
        if (existing != null) {
            db.delete(
                "import_records",
                "source_platform = ? AND (source_id = ? OR source_id LIKE ?)",
                arrayOf(sourcePlatform, sourceId, "$sourceId#%"),
            )
        }
        val now = System.currentTimeMillis()
        val playlistId = UUID.randomUUID().toString()
        db.insert(
            "playlists",
            null,
            ContentValues().apply {
                put("id", playlistId)
                put("name", name)
                put("description", description)
                put("created_at", now)
                put("updated_at", now)
                put("source_platform", sourcePlatform)
                put("source_import_id", importId)
                put("imported_at", now)
                put("original_source_identifier", sourceId)
            },
        )
        var added = 0
        var duplicates = 0
        tracks.forEachIndexed { index, track ->
            db.putTrack(track)
            val duplicate = db.rawQuery(
                "SELECT 1 FROM playlist_tracks WHERE playlist_id = ? AND track_id = ? LIMIT 1",
                arrayOf(playlistId, track.id),
            ).use { it.moveToFirst() }
            if (duplicate) {
                duplicates++
            } else {
                db.insert(
                    "playlist_tracks",
                    null,
                    ContentValues().apply {
                        put("entry_id", UUID.randomUUID().toString())
                        put("playlist_id", playlistId)
                        put("track_id", track.id)
                        put("position", index + 1)
                        put("added_at", now)
                        put("source_platform", sourcePlatform)
                        put("source_import_id", importId)
                        put("imported_at", now)
                    },
                )
                added++
            }
        }
        db.putImportRecord(sourcePlatform, sourceId, "playlist", playlistId, importId)
        db.enqueue(SyncEntityType.PLAYLIST, playlistId)
        ImportedPlaylistResult(playlistId, alreadyImported = false, tracksAdded = added, duplicatesSkipped = duplicates)
    }

    override suspend fun addImportedLike(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        track: Track,
    ): Boolean = withDb { db ->
        if (db.importRecord(sourcePlatform, sourceId, "like") != null) return@withDb false
        db.putTrack(track)
        db.insertWithOnConflict(
            "liked_tracks",
            null,
            ContentValues().apply {
                put("track_id", track.id)
                put("added_at", System.currentTimeMillis())
                put("source_platform", sourcePlatform)
                put("source_import_id", importId)
                put("imported_at", System.currentTimeMillis())
                put("original_source_identifier", sourceId)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        db.putImportRecord(sourcePlatform, sourceId, "like", track.id, importId)
        true
    }

    override suspend fun addImportedAlbum(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        album: Album,
    ): Boolean = withDb { db ->
        if (db.importRecord(sourcePlatform, sourceId, "album") != null) return@withDb false
        db.putAlbum(
            album,
            System.currentTimeMillis(),
            ImportProvenance(sourcePlatform, importId, System.currentTimeMillis(), originalSourceIdentifier = sourceId),
        )
        db.putImportRecord(sourcePlatform, sourceId, "album", album.id, importId)
        db.enqueue(SyncEntityType.LIKED_ALBUM, album.id)
        true
    }

    override suspend fun addImportedArtist(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        artist: Artist,
    ): Boolean = withDb { db ->
        if (db.importRecord(sourcePlatform, sourceId, "artist") != null) return@withDb false
        db.putArtist(
            artist,
            System.currentTimeMillis(),
            ImportProvenance(sourcePlatform, importId, System.currentTimeMillis(), originalSourceIdentifier = sourceId),
        )
        db.putImportRecord(sourcePlatform, sourceId, "artist", artist.id, importId)
        db.enqueue(SyncEntityType.FOLLOWED_ARTIST, artist.id)
        true
    }

    override suspend fun addImportedHistory(
        sourcePlatform: String,
        importId: String,
        rows: List<HistoryImportRow>,
    ): Pair<Int, Int> = withDb { db ->
        var added = 0
        var skipped = 0
        rows.forEach { row ->
            val sourceId = row.event.sourceEventId?.takeIf { it.isNotBlank() }
                ?: row.event.sourceKey.ifBlank { "${row.track.id}-${row.event.timestampMs}" }
            if (db.importRecord(sourcePlatform, sourceId, "history") != null) {
                skipped++
                return@forEach
            }
            db.putTrack(row.track)
            val syncId = UUID.randomUUID().toString()
            db.insert(
                "history",
                null,
                ContentValues().apply {
                    put("track_id", row.track.id)
                    put("played_at", row.event.timestampMs)
                    put("played_ms", row.event.playedMs)
                    put("completed", if (row.event.completed) 1 else 0)
                    put("skipped", if (row.event.skipped) 1 else 0)
                    put("sync_id", syncId)
                    put("source_platform", sourcePlatform)
                    put("source_import_id", importId)
                    put("source_event_id", sourceId)
                    put("imported_at", System.currentTimeMillis())
                },
            )
            db.putImportRecord(sourcePlatform, sourceId, "history", syncId, importId)
            added++
        }
        added to skipped
    }

    override suspend fun addImportedSearches(
        sourcePlatform: String,
        importId: String,
        rows: List<SearchImportRow>,
    ): Int = withDb { db ->
        var added = 0
        rows.forEach { row ->
            val sourceId = row.search.sourceKey.ifBlank { row.search.query.trim().lowercase() }
            if (db.importRecord(sourcePlatform, sourceId, "search") != null) return@forEach
            val key = row.search.query.trim().lowercase()
            if (key.isBlank()) return@forEach
            val id = UUID.randomUUID().toString()
            db.insertWithOnConflict(
                "search_history",
                null,
                ContentValues().apply {
                    put("id", id)
                    put("query_key", key)
                    put("query", row.search.query.trim())
                    put("searched_at", row.search.timestampMs)
                    put("updated_at", row.search.timestampMs)
                    put("source_platform", sourcePlatform)
                    put("source_import_id", importId)
                    put("source_event_id", sourceId)
                    put("imported_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            db.putImportRecord(sourcePlatform, sourceId, "search", id, importId)
            added++
        }
        added
    }

    override suspend fun undoImport(importId: String): UndoImportResult = withDb { db ->
        fun count(table: String): Int = db.rawQuery(
            "SELECT COUNT(*) FROM $table WHERE source_import_id = ?",
            arrayOf(importId),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

        val playlists = count("playlists")
        val tracks = count("playlist_tracks")
        val likes = count("liked_tracks")
        val albums = count("liked_albums")
        val artists = count("followed_artists")
        val history = count("history")
        val searches = count("search_history")

        db.rawQuery("SELECT id FROM playlists WHERE source_import_id = ?", arrayOf(importId)).use { rows ->
            while (rows.moveToNext()) {
                db.delete("playlist_tracks", "playlist_id = ?", arrayOf(rows.getString(0)))
                db.delete("playlist_plays", "playlist_id = ?", arrayOf(rows.getString(0)))
            }
        }
        listOf("playlists", "liked_tracks", "liked_albums", "followed_artists", "history", "search_history")
            .forEach { db.delete(it, "source_import_id = ?", arrayOf(importId)) }
        db.delete("import_records", "import_id = ?", arrayOf(importId))
        db.update(
            "import_batches",
            ContentValues().apply { put("deleted_at", System.currentTimeMillis()) },
            "id = ?",
            arrayOf(importId),
        )
        db.enqueue(SyncEntityType.IMPORT_BATCH, importId)
        UndoImportResult(playlists, tracks, likes, albums, artists, history, searches)
    }

    // ------------------------------------------------------------------- sync

    private fun SQLiteDatabase.syncValue(key: String): String? = rawQuery(
        "SELECT value FROM sync_state WHERE key = ?",
        arrayOf(key),
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun SQLiteDatabase.putSyncValue(key: String, value: String) {
        insertWithOnConflict(
            "sync_state",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    private fun SQLiteDatabase.enqueue(type: SyncEntityType, id: String, delete: Boolean = false) {
        val now = System.currentTimeMillis()
        insertWithOnConflict(
            "sync_outbox",
            null,
            ContentValues().apply {
                put("entity_type", type.wire)
                put("entity_id", id)
                put("operation", if (delete) SyncOperation.DELETE.wire else SyncOperation.UPSERT.wire)
                put("changed_at", now)
                put("account_id", syncValue("account_id"))
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        if (delete) {
            insertWithOnConflict(
                "sync_tombstones",
                null,
                ContentValues().apply {
                    put("entity_type", type.wire)
                    put("entity_id", id)
                    put("changed_at", now)
                    put("account_id", syncValue("account_id"))
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    override suspend fun deviceId(): String = withDb { db ->
        db.syncValue("device_id") ?: UUID.randomUUID().toString().also { db.putSyncValue("device_id", it) }
    }

    override suspend fun activeAccountId(): String? = withDb { it.syncValue("account_id") }

    override suspend fun activeAccountEmail(): String? = withDb { it.syncValue("account_email") }

    override suspend fun associateAccount(accountId: String, email: String): Boolean = withDb { db ->
        val existing = db.syncValue("account_id")
        if (existing != null && existing != accountId) return@withDb false
        db.putSyncValue("account_id", accountId)
        db.putSyncValue("account_email", email)
        db.update("sync_outbox", ContentValues().apply { put("account_id", accountId) }, "account_id IS NULL", null)
        db.update("sync_tombstones", ContentValues().apply { put("account_id", accountId) }, "account_id IS NULL", null)
        true
    }

    override suspend fun bootstrapAccount(accountId: String, includeSearchHistory: Boolean) = withDb { db ->
        val key = "bootstrap:$accountId"
        if (db.syncValue(key) == "1") return@withDb
        listOf(
            SyncEntityType.PLAYLIST to "SELECT id FROM playlists",
            SyncEntityType.LIKED_ALBUM to "SELECT id FROM liked_albums",
            SyncEntityType.FOLLOWED_ARTIST to "SELECT id FROM followed_artists",
            SyncEntityType.IMPORT_BATCH to "SELECT id FROM import_batches WHERE deleted_at IS NULL",
        ).forEach { (type, sql) ->
            db.rawQuery(sql, null).use { rows -> while (rows.moveToNext()) db.enqueue(type, rows.getString(0)) }
        }
        db.rawQuery(
            "SELECT l.track_id FROM liked_tracks l JOIN tracks t ON t.id = l.track_id WHERE t.source NOT IN ('LOCAL','ARCHIVED')",
            null,
        ).use { rows -> while (rows.moveToNext()) db.enqueue(SyncEntityType.LIKED_SONG, rows.getString(0)) }
        db.rawQuery(
            """
            SELECT h.sync_id FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE h.sync_id IS NOT NULL AND t.source NOT IN ('LOCAL','ARCHIVED')
            """.trimIndent(),
            null,
        ).use { rows -> while (rows.moveToNext()) db.enqueue(SyncEntityType.HISTORY, rows.getString(0)) }
        if (includeSearchHistory) {
            db.rawQuery("SELECT id FROM search_history", null)
                .use { rows -> while (rows.moveToNext()) db.enqueue(SyncEntityType.SEARCH_HISTORY, rows.getString(0)) }
        }
        if (db.syncValue("preferences_set") == "1") {
            db.enqueue(SyncEntityType.PREFERENCES, "preferences")
        }
        db.putSyncValue(key, "1")
        Unit
    }

    override suspend fun pendingChanges(limit: Int, excludeSearchHistory: Boolean): List<PendingChange> = withDb { db ->
        db.rawQuery(
            """
            SELECT entity_type, entity_id, operation, changed_at, account_id FROM sync_outbox
            WHERE (? = 0 OR entity_type <> 'search_history')
            ORDER BY changed_at ASC, seq ASC LIMIT ?
            """.trimIndent(),
            arrayOf(if (excludeSearchHistory) "1" else "0", limit.toString()),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val type = SyncEntityType.fromWire(rows.getString(0)) ?: continue
                    add(
                        PendingChange(
                            entityType = type,
                            entityId = rows.getString(1),
                            operation = if (rows.getString(2) == SyncOperation.DELETE.wire) SyncOperation.DELETE else SyncOperation.UPSERT,
                            changedAt = rows.getLong(3),
                            accountId = rows.getStringOrNull("account_id"),
                        ),
                    )
                }
            }
        }
    }

    override suspend fun clearPending(change: PendingChange) = withDb { db ->
        db.delete(
            "sync_outbox",
            "entity_type = ? AND entity_id = ? AND changed_at = ?",
            arrayOf(change.entityType.wire, change.entityId, change.changedAt.toString()),
        )
        Unit
    }

    override suspend fun pendingTombstones(limit: Int): List<SyncTombstone> = withDb { db ->
        db.rawQuery(
            "SELECT entity_type, entity_id, changed_at, account_id FROM sync_tombstones ORDER BY changed_at ASC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val type = SyncEntityType.fromWire(rows.getString(0)) ?: continue
                    add(SyncTombstone(type, rows.getString(1), rows.getLong(2), rows.getStringOrNull("account_id")))
                }
            }
        }
    }

    override suspend fun clearTombstone(tombstone: SyncTombstone) = withDb { db ->
        db.delete(
            "sync_tombstones",
            "entity_type = ? AND entity_id = ?",
            arrayOf(tombstone.entityType.wire, tombstone.entityId),
        )
        Unit
    }

    override suspend fun pendingFor(entityType: SyncEntityType, entityId: String): Boolean = withDb { db ->
        db.rawQuery(
            "SELECT 1 FROM sync_outbox WHERE entity_type = ? AND entity_id = ? LIMIT 1",
            arrayOf(entityType.wire, entityId),
        ).use { it.moveToFirst() }
    }

    override suspend fun pendingCount(excludeSearchHistory: Boolean): Int = withDb { db ->
        db.rawQuery(
            "SELECT COUNT(*) FROM sync_outbox WHERE (? = 0 OR entity_type <> 'search_history')",
            arrayOf(if (excludeSearchHistory) "1" else "0"),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    override suspend fun playlistForSync(playlistId: String): SyncedPlaylist? = withDb { db ->
        val playlist = db.rawQuery("SELECT * FROM playlists WHERE id = ?", arrayOf(playlistId))
            .use { if (it.moveToFirst()) it.toPlaylist() else null } ?: return@withDb null
        val entries = db.rawQuery(
            """
            SELECT t.*, pt.entry_id AS entry_id, pt.added_at AS entry_added_at, pt.position AS entry_position,
                   pt.source_platform AS entry_source_platform, pt.source_import_id AS entry_source_import_id,
                   pt.imported_at AS entry_imported_at
            FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
            WHERE pt.playlist_id = ? ORDER BY pt.position ASC
            """.trimIndent(),
            arrayOf(playlistId),
        ).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(
                        PlaylistTrackEntry(
                            track = rows.toTrack(),
                            addedAt = rows.getLong(rows.getColumnIndexOrThrow("entry_added_at")),
                            entryId = rows.getString(rows.getColumnIndexOrThrow("entry_id")),
                            position = rows.getInt(rows.getColumnIndexOrThrow("entry_position")),
                        ),
                    )
                }
            }
        }
        SyncedPlaylist(playlist, entries)
    }

    override suspend fun likeForSync(trackId: String): SyncedLike? = withDb { db ->
        db.rawQuery(
            "SELECT t.*, l.added_at AS like_added_at FROM liked_tracks l JOIN tracks t ON t.id = l.track_id WHERE l.track_id = ?",
            arrayOf(trackId),
        ).use { if (it.moveToFirst()) SyncedLike(it.toTrack(), it.getLong(it.getColumnIndexOrThrow("like_added_at"))) else null }
    }

    override suspend fun albumForSync(albumId: String): SyncedAlbum? = withDb { db ->
        likedAlbumsSync(db, albumId)
    }

    private fun likedAlbumsSync(db: SQLiteDatabase, albumId: String): SyncedAlbum? =
        db.rawQuery("SELECT * FROM liked_albums WHERE id = ?", arrayOf(albumId)).use { rows ->
            if (!rows.moveToFirst()) return null
            SyncedAlbum(
                album = Album(
                    id = rows.getString(rows.getColumnIndexOrThrow("id")),
                    title = rows.getString(rows.getColumnIndexOrThrow("title")),
                    artist = rows.getString(rows.getColumnIndexOrThrow("artist")),
                    artworkUrl = rows.getStringOrNull("artwork_url"),
                    year = rows.getIntOrNull("year"),
                    trackCount = rows.getInt(rows.getColumnIndexOrThrow("track_count")),
                    genre = rows.getStringOrNull("genre"),
                    artistId = rows.getStringOrNull("artist_id"),
                ),
                addedAt = rows.getLong(rows.getColumnIndexOrThrow("added_at")),
            )
        }

    override suspend fun importBatchForSync(importId: String): SyncedImportBatch? = withDb { db ->
        db.rawQuery("SELECT * FROM import_batches WHERE id = ?", arrayOf(importId)).use { rows ->
            if (!rows.moveToFirst()) return@withDb null
            SyncedImportBatch(
                id = rows.getString(rows.getColumnIndexOrThrow("id")),
                sourcePlatform = rows.getString(rows.getColumnIndexOrThrow("source_platform")),
                fingerprint = rows.getString(rows.getColumnIndexOrThrow("fingerprint")),
                importedAt = rows.getLong(rows.getColumnIndexOrThrow("imported_at")),
                summary = rows.getString(rows.getColumnIndexOrThrow("summary")),
                playlists = rows.getIntOrNull("playlists_count") ?: 0,
                tracks = rows.getIntOrNull("tracks_count") ?: 0,
                likes = rows.getIntOrNull("likes_count") ?: 0,
                albums = rows.getIntOrNull("albums_count") ?: 0,
                artists = rows.getIntOrNull("artists_count") ?: 0,
                history = rows.getIntOrNull("history_count") ?: 0,
                searches = rows.getIntOrNull("searches_count") ?: 0,
                deletedAt = rows.getLongOrNull("deleted_at"),
            )
        }
    }

    override suspend fun followForSync(artistId: String): SyncedFollow? = withDb { db ->
        db.rawQuery("SELECT * FROM followed_artists WHERE id = ?", arrayOf(artistId)).use { rows ->
            if (!rows.moveToFirst()) return@withDb null
            SyncedFollow(
                artist = Artist(
                    id = rows.getString(rows.getColumnIndexOrThrow("id")),
                    name = rows.getString(rows.getColumnIndexOrThrow("name")),
                    imageUrl = rows.getStringOrNull("image_url"),
                    genre = rows.getStringOrNull("genre"),
                ),
                addedAt = rows.getLong(rows.getColumnIndexOrThrow("added_at")),
            )
        }
    }

    override suspend fun historyForSync(syncId: String): SyncedHistory? = withDb { db ->
        db.rawQuery(
            "SELECT t.*, h.played_at AS sync_played_at, h.played_ms AS sync_played_ms, " +
                "h.completed AS sync_completed, h.skipped AS sync_skipped " +
                "FROM history h JOIN tracks t ON t.id = h.track_id WHERE h.sync_id = ?",
            arrayOf(syncId),
        ).use { rows ->
            if (!rows.moveToFirst()) return@withDb null
            SyncedHistory(
                syncId = syncId,
                track = rows.toTrack(),
                playedAt = rows.getLong(rows.getColumnIndexOrThrow("sync_played_at")),
                playedMs = rows.getLong(rows.getColumnIndexOrThrow("sync_played_ms")),
                completed = rows.getInt(rows.getColumnIndexOrThrow("sync_completed")) == 1,
                skipped = rows.getInt(rows.getColumnIndexOrThrow("sync_skipped")) == 1,
            )
        }
    }

    override suspend fun searchForSync(id: String): SyncedSearch? = withDb { db ->
        db.rawQuery("SELECT * FROM search_history WHERE id = ?", arrayOf(id)).use { rows ->
            if (!rows.moveToFirst()) return@withDb null
            SyncedSearch(
                id = rows.getString(rows.getColumnIndexOrThrow("id")),
                queryKey = rows.getString(rows.getColumnIndexOrThrow("query_key")),
                query = rows.getString(rows.getColumnIndexOrThrow("query")),
                searchedAt = rows.getLong(rows.getColumnIndexOrThrow("searched_at")),
            )
        }
    }

    override suspend fun preferencesForSync(): SyncedPreferences = withDb { db ->
        fun value(key: String, default: String): String = db.rawQuery(
            "SELECT value FROM settings WHERE key = ?",
            arrayOf(key),
        ).use { if (it.moveToFirst()) it.getString(0) else default }
        SyncedPreferences(
            market = value("market", "IN"),
            autoplayEnabled = value("autoplayEnabled", "true").toBooleanStrictOrNull() ?: true,
            syncSearchHistory = value("syncSearchHistory", "false").toBooleanStrictOrNull() ?: false,
            pinnedPlaylistIds = value("pinnedPlaylistIds", "")
                .split('\n')
                .filter { it.isNotBlank() }
                .toSet(),
            updatedAt = System.currentTimeMillis(),
        )
    }

    override suspend fun applyRemotePlaylist(sync: SyncedPlaylist) = withDb { db ->
        val playlist = sync.playlist
        // Covers are local to the device and are not part of the sync payload.
        val localCover = db.rawQuery(
            "SELECT cover_url FROM playlists WHERE id = ?",
            arrayOf(playlist.id),
        ).use { runCatching { if (it.moveToFirst()) it.getString(0) else null }.getOrNull() }
        db.insertWithOnConflict(
            "playlists",
            null,
            ContentValues().apply {
                put("id", playlist.id)
                put("name", playlist.name)
                put("description", playlist.description)
                put("cover_url", localCover)
                put("created_at", playlist.createdAt)
                put("updated_at", System.currentTimeMillis())
                put("source_platform", sync.provenance?.sourcePlatform)
                put("source_import_id", sync.provenance?.sourceImportId)
                put("imported_at", sync.provenance?.importedAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        db.delete("playlist_tracks", "playlist_id = ?", arrayOf(playlist.id))
        sync.entries.forEachIndexed { index, entry ->
            db.putTrack(entry.track)
            db.insert(
                "playlist_tracks",
                null,
                ContentValues().apply {
                    put("entry_id", entry.entryId.ifBlank { UUID.randomUUID().toString() })
                    put("playlist_id", playlist.id)
                    put("track_id", entry.track.id)
                    put("position", index + 1)
                    put("added_at", entry.addedAt)
                },
            )
        }
        db.delete("sync_outbox", "entity_type = 'playlist' AND entity_id = ?", arrayOf(playlist.id))
        Unit
    }

    override suspend fun applyRemotePlaylistDelete(playlistId: String) = withDb { db ->
        db.delete("playlists", "id = ?", arrayOf(playlistId))
        db.delete("playlist_tracks", "playlist_id = ?", arrayOf(playlistId))
        db.delete("sync_outbox", "entity_type = 'playlist' AND entity_id = ?", arrayOf(playlistId))
        Unit
    }

    override suspend fun applyRemoteLike(sync: SyncedLike) = withDb { db ->
        if (sync.deletedAt != null) {
            db.delete("liked_tracks", "track_id = ?", arrayOf(sync.track.id))
        } else {
            db.putTrack(sync.track)
            db.insertWithOnConflict(
                "liked_tracks",
                null,
                ContentValues().apply {
                    put("track_id", sync.track.id)
                    put("added_at", sync.addedAt)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
        db.delete("sync_outbox", "entity_type = 'liked_song' AND entity_id = ?", arrayOf(sync.track.id))
        Unit
    }

    override suspend fun applyRemoteAlbum(sync: SyncedAlbum) = withDb { db ->
        if (sync.deletedAt != null) {
            db.delete("liked_albums", "id = ?", arrayOf(sync.album.id))
        } else {
            db.putAlbum(sync.album, sync.addedAt)
        }
        db.delete("sync_outbox", "entity_type = 'liked_album' AND entity_id = ?", arrayOf(sync.album.id))
        Unit
    }

    override suspend fun applyRemoteFollow(sync: SyncedFollow) = withDb { db ->
        if (sync.deletedAt != null) {
            db.delete("followed_artists", "id = ?", arrayOf(sync.artist.id))
        } else {
            db.putArtist(sync.artist, sync.addedAt)
        }
        db.delete("sync_outbox", "entity_type = 'followed_artist' AND entity_id = ?", arrayOf(sync.artist.id))
        Unit
    }

    override suspend fun applyRemoteImportBatch(batch: SyncedImportBatch) = withDb { db ->
        db.insertWithOnConflict(
            "import_batches",
            null,
            ContentValues().apply {
                put("id", batch.id)
                put("source_platform", batch.sourcePlatform)
                put("fingerprint", batch.fingerprint)
                put("imported_at", batch.importedAt)
                put("summary", batch.summary)
                put("playlists_count", batch.playlists)
                put("tracks_count", batch.tracks)
                put("likes_count", batch.likes)
                put("albums_count", batch.albums)
                put("artists_count", batch.artists)
                put("history_count", batch.history)
                put("searches_count", batch.searches)
                put("deleted_at", batch.deletedAt)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        db.delete("sync_outbox", "entity_type = 'import_batch' AND entity_id = ?", arrayOf(batch.id))
        Unit
    }

    override suspend fun applyRemoteHistory(sync: SyncedHistory) = withDb { db ->
        if (sync.deletedAt != null) {
            db.delete("history", "sync_id = ?", arrayOf(sync.syncId))
        } else {
            val exists = db.rawQuery("SELECT 1 FROM history WHERE sync_id = ?", arrayOf(sync.syncId)).use { it.moveToFirst() }
            if (!exists) {
                db.putTrack(sync.track)
                db.insert(
                    "history",
                    null,
                    ContentValues().apply {
                        put("track_id", sync.track.id)
                        put("played_at", sync.playedAt)
                        put("played_ms", sync.playedMs)
                        put("completed", if (sync.completed) 1 else 0)
                        put("skipped", if (sync.skipped) 1 else 0)
                        put("sync_id", sync.syncId)
                    },
                )
            }
        }
        db.delete("sync_outbox", "entity_type = 'history' AND entity_id = ?", arrayOf(sync.syncId))
        Unit
    }

    override suspend fun applyRemoteSearch(sync: SyncedSearch) = withDb { db ->
        if (sync.deletedAt != null) {
            db.delete("search_history", "id = ?", arrayOf(sync.id))
        } else {
            db.insertWithOnConflict(
                "search_history",
                null,
                ContentValues().apply {
                    put("id", sync.id)
                    put("query_key", sync.queryKey)
                    put("query", sync.query)
                    put("searched_at", sync.searchedAt)
                    put("updated_at", sync.searchedAt)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
        db.delete("sync_outbox", "entity_type = 'search_history' AND entity_id = ?", arrayOf(sync.id))
        Unit
    }

    override suspend fun clearSyncQueue() = withDb { db ->
        db.delete("sync_outbox", null, null)
        db.delete("sync_tombstones", null, null)
        Unit
    }

    override suspend fun applyRemotePreferences(preferences: SyncedPreferences) = withDb { db ->
        listOf(
            "market" to preferences.market,
            "autoplayEnabled" to preferences.autoplayEnabled.toString(),
            "syncSearchHistory" to preferences.syncSearchHistory.toString(),
            "pinnedPlaylistIds" to preferences.pinnedPlaylistIds.joinToString("\n"),
        ).forEach { (key, value) ->
            db.insertWithOnConflict(
                "settings",
                null,
                ContentValues().apply {
                    put("key", key)
                    put("value", value)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
        db.putSyncValue("preferences_updated_at", preferences.updatedAt.toString())
        db.putSyncValue("preferences_set", "1")
        db.delete("sync_outbox", "entity_type = 'preferences'", null)
        Unit
    }

    override suspend fun syncCursor(key: String): String? = withDb { db ->
        db.rawQuery("SELECT value FROM sync_cursors WHERE key = ?", arrayOf(key))
            .use { if (it.moveToFirst()) it.getString(0) else null }
    }

    override suspend fun setSyncCursor(key: String, value: String) = withDb { db ->
        db.insertWithOnConflict(
            "sync_cursors",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        Unit
    }

    override suspend fun markSyncComplete(atMillis: Long, pullStartedAt: Long) = withDb { db ->
        db.putSyncValue("last_synced_at", atMillis.toString())
        db.putSyncValue("last_pull_at", pullStartedAt.toString())
        Unit
    }

    override suspend fun lastSyncedAt(): Long? = withDb { it.syncValue("last_synced_at")?.toLongOrNull() }

    override suspend fun lastPullAt(): Long? = withDb { it.syncValue("last_pull_at")?.toLongOrNull() }

    override suspend fun upsertCloudTracks(tracks: List<Track>) = withDb { db ->
        tracks.forEach { db.putTrack(it) }
        Unit
    }

    override suspend fun cloudTracks(ids: List<String>): Map<String, Track> = withDb { db ->
        if (ids.isEmpty()) return@withDb emptyMap()
        val placeholders = ids.joinToString(",") { "?" }
        db.rawQuery("SELECT * FROM tracks WHERE id IN ($placeholders)", ids.toTypedArray()).use { rows ->
            buildMap { while (rows.moveToNext()) rows.toTrack().let { put(it.id, it) } }
        }
    }

    fun close() = helper.close()

    /**
     * Empties every ReVibe table in one transaction. Used by the local-data reset:
     * the schema is kept so the next launch has a working, empty library even if
     * the operating system still holds the database file open.
     */
    suspend fun clearAllLocalData() = withDb { db ->
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%'",
            null,
        ).use { rows ->
            while (rows.moveToNext()) tables += rows.getString(0)
        }
        tables.forEach { table ->
            val quoted = table.replace("\"", "\"\"")
            db.execSQL("DELETE FROM \"$quoted\"")
        }
        runCatching { db.execSQL("DELETE FROM sqlite_sequence") }
        Unit
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "revibe.db", null, 3) {
        init {
            setWriteAheadLoggingEnabled(true)
        }

        override fun onConfigure(db: SQLiteDatabase) {
            db.setForeignKeyConstraintsEnabled(false)
        }

        override fun onCreate(db: SQLiteDatabase) {
            SCHEMA.forEach(db::execSQL)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN cover_url TEXT")
            }
            if (oldVersion < 3) {
                db.execSQL(MATCH_SCHEMA)
            }
        }

        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private companion object {
        const val PREFERENCES_ID = "preferences"
        val SYNCED_SETTINGS = setOf("market", "autoplayEnabled", "syncSearchHistory", "pinnedPlaylistIds")

        /**
         * The desktop schema at v5 plus the provenance columns import and sync
         * need. Android installs start here; there is no migration ladder.
         */
        val MATCH_SCHEMA = """
            CREATE TABLE IF NOT EXISTS spotify_matches (
                source_platform TEXT NOT NULL, source_key TEXT NOT NULL,
                video_id TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL,
                album TEXT NOT NULL, duration_ms INTEGER NOT NULL DEFAULT 0, artwork_url TEXT,
                confidence REAL NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL, PRIMARY KEY(source_platform, source_key)
            )
            """.trimIndent()

        val SCHEMA = listOf(
            """
            CREATE TABLE IF NOT EXISTS tracks (
                id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL,
                duration_ms INTEGER NOT NULL DEFAULT 0, artwork_url TEXT, stream_url TEXT,
                source TEXT NOT NULL, artist_id TEXT, album_id TEXT, year INTEGER, track_number INTEGER,
                genre TEXT, explicit INTEGER NOT NULL DEFAULT 0, local_path TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS liked_tracks (
                track_id TEXT PRIMARY KEY, added_at INTEGER NOT NULL,
                source_platform TEXT, source_import_id TEXT, imported_at INTEGER, original_source_identifier TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS liked_albums (
                id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, artwork_url TEXT,
                year INTEGER, track_count INTEGER NOT NULL DEFAULT 0, genre TEXT, artist_id TEXT,
                added_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT,
                imported_at INTEGER, original_source_identifier TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS followed_artists (
                id TEXT PRIMARY KEY, name TEXT NOT NULL, image_url TEXT, genre TEXT,
                added_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT,
                imported_at INTEGER, original_source_identifier TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '',
                cover_url TEXT,
                created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
                source_platform TEXT, source_import_id TEXT, imported_at INTEGER, original_source_identifier TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                entry_id TEXT PRIMARY KEY, playlist_id TEXT NOT NULL, track_id TEXT NOT NULL,
                position INTEGER NOT NULL, added_at INTEGER NOT NULL,
                source_platform TEXT, source_import_id TEXT, imported_at INTEGER
            )
            """.trimIndent(),
            "CREATE TABLE IF NOT EXISTS playlist_plays (playlist_id TEXT PRIMARY KEY, played_at INTEGER NOT NULL)",
            """
            CREATE TABLE IF NOT EXISTS history (
                id INTEGER PRIMARY KEY AUTOINCREMENT, track_id TEXT NOT NULL, played_at INTEGER NOT NULL,
                played_ms INTEGER NOT NULL DEFAULT 0, completed INTEGER NOT NULL DEFAULT 0,
                skipped INTEGER NOT NULL DEFAULT 0, sync_id TEXT,
                source_platform TEXT, source_import_id TEXT, source_event_id TEXT, imported_at INTEGER,
                source_uri TEXT, source_event_key TEXT, source_start_reason TEXT,
                source_end_reason TEXT, source_shuffle INTEGER, source_device TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lyrics_cache (
                track_id TEXT PRIMARY KEY, plain TEXT, synced TEXT, source TEXT NOT NULL, fetched_at INTEGER NOT NULL
            )
            """.trimIndent(),
            "CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS recommendation_cache (id INTEGER PRIMARY KEY CHECK (id = 1), refreshed_at INTEGER NOT NULL, payload TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS scan_folders (path TEXT PRIMARY KEY, added_at INTEGER NOT NULL)",
            "CREATE TABLE IF NOT EXISTS local_files (path TEXT PRIMARY KEY, mtime INTEGER NOT NULL)",
            """
            CREATE TABLE IF NOT EXISTS search_history (
                id TEXT PRIMARY KEY, query_key TEXT NOT NULL UNIQUE, query TEXT NOT NULL,
                searched_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
                source_platform TEXT, source_import_id TEXT, source_event_id TEXT,
                imported_at INTEGER, source_result_uris TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS import_batches (
                id TEXT PRIMARY KEY, source_platform TEXT NOT NULL, fingerprint TEXT NOT NULL,
                imported_at INTEGER NOT NULL, summary TEXT NOT NULL,
                playlists_count INTEGER NOT NULL DEFAULT 0, tracks_count INTEGER NOT NULL DEFAULT 0,
                likes_count INTEGER NOT NULL DEFAULT 0, albums_count INTEGER NOT NULL DEFAULT 0,
                artists_count INTEGER NOT NULL DEFAULT 0, history_count INTEGER NOT NULL DEFAULT 0,
                searches_count INTEGER NOT NULL DEFAULT 0, deleted_at INTEGER,
                UNIQUE(source_platform, fingerprint)
            )
            """.trimIndent(),
            MATCH_SCHEMA,
            """
            CREATE TABLE IF NOT EXISTS import_records (
                source_platform TEXT NOT NULL, source_id TEXT NOT NULL, entity_type TEXT NOT NULL,
                local_id TEXT NOT NULL, import_id TEXT NOT NULL, imported_at INTEGER NOT NULL,
                original_uri TEXT, PRIMARY KEY(source_platform, source_id, entity_type)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS sync_outbox (
                seq INTEGER PRIMARY KEY AUTOINCREMENT, entity_type TEXT NOT NULL, entity_id TEXT NOT NULL,
                operation TEXT NOT NULL, changed_at INTEGER NOT NULL, account_id TEXT,
                UNIQUE(entity_type, entity_id)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS sync_tombstones (
                entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, changed_at INTEGER NOT NULL,
                account_id TEXT, PRIMARY KEY(entity_type, entity_id)
            )
            """.trimIndent(),
            "CREATE TABLE IF NOT EXISTS sync_state (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS sync_cursors (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
            "CREATE INDEX IF NOT EXISTS history_played_at ON history(played_at DESC)",
            "CREATE UNIQUE INDEX IF NOT EXISTS history_sync_id ON history(sync_id)",
            "CREATE INDEX IF NOT EXISTS playlist_position ON playlist_tracks(playlist_id, position)",
            "CREATE INDEX IF NOT EXISTS playlist_plays_played_at ON playlist_plays(played_at DESC)",
            "CREATE INDEX IF NOT EXISTS tracks_local ON tracks(local_path)",
            "CREATE INDEX IF NOT EXISTS search_history_searched ON search_history(searched_at DESC)",
            "CREATE INDEX IF NOT EXISTS sync_outbox_changed ON sync_outbox(changed_at ASC)",
            "CREATE INDEX IF NOT EXISTS sync_tombstones_changed ON sync_tombstones(changed_at ASC)",
        )
    }
}
