@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.data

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
import com.revibe.platform.currentTimeMillis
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Foundation.NSUUID

/**
 * iOS persistence: the same SQLite schema and sync rules as the desktop store,
 * implemented on Apple's system SQLite through Kotlin/Native.
 *
 * The released Windows and Android stores are untouched. iOS starts from schema
 * version 5, so only additive migrations are needed for future changes.
 */
class IosLibraryStore(path: String) : LibraryStore, SyncStore, ImportStore {

    private val db = IosSqlite(path)
    private val mutex = Mutex()

    init {
        createSchema()
    }

    private suspend fun <T> withDb(block: () -> T): T = withContext(Dispatchers.Default) {
        mutex.withLock { block() }
    }

    /** Releases the SQLite handle before a local-data reset deletes the file. */
    fun close() {
        db.close()
    }

    // ------------------------------------------------------------------ schema

    private fun createSchema() {
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS tracks (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                artwork_url TEXT,
                stream_url TEXT,
                source TEXT NOT NULL,
                artist_id TEXT,
                album_id TEXT,
                year INTEGER,
                track_number INTEGER,
                genre TEXT,
                explicit INTEGER NOT NULL DEFAULT 0,
                local_path TEXT
            )
            """.trimIndent(),
        )
        db.exec("CREATE TABLE IF NOT EXISTS liked_tracks (track_id TEXT PRIMARY KEY, added_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT, imported_at INTEGER, original_source_identifier TEXT)")
        db.exec("CREATE TABLE IF NOT EXISTS liked_albums (id TEXT PRIMARY KEY, title TEXT NOT NULL, artist TEXT NOT NULL, artwork_url TEXT, year INTEGER, track_count INTEGER NOT NULL DEFAULT 0, genre TEXT, artist_id TEXT, added_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT, imported_at INTEGER, original_source_identifier TEXT)")
        db.exec("CREATE TABLE IF NOT EXISTS followed_artists (id TEXT PRIMARY KEY, name TEXT NOT NULL, image_url TEXT, genre TEXT, added_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT, imported_at INTEGER, original_source_identifier TEXT)")
        db.exec("CREATE TABLE IF NOT EXISTS playlists (id TEXT PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', cover_url TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT, imported_at INTEGER, original_source_identifier TEXT)")
        db.exec("CREATE TABLE IF NOT EXISTS playlist_tracks (entry_id TEXT PRIMARY KEY, playlist_id TEXT NOT NULL, track_id TEXT NOT NULL, position INTEGER NOT NULL, added_at INTEGER NOT NULL, source_platform TEXT, source_import_id TEXT, imported_at INTEGER)")
        db.exec("CREATE TABLE IF NOT EXISTS playlist_plays (playlist_id TEXT PRIMARY KEY, played_at INTEGER NOT NULL)")
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_id TEXT NOT NULL,
                played_at INTEGER NOT NULL,
                played_ms INTEGER NOT NULL DEFAULT 0,
                completed INTEGER NOT NULL DEFAULT 0,
                skipped INTEGER NOT NULL DEFAULT 0,
                sync_id TEXT,
                source_import_id TEXT,
                source_platform TEXT,
                source_event_id TEXT,
                imported_at INTEGER,
                source_uri TEXT,
                source_event_key TEXT,
                source_start_reason TEXT,
                source_end_reason TEXT,
                source_shuffle TEXT,
                source_device TEXT
            )
            """.trimIndent(),
        )
        db.exec("CREATE TABLE IF NOT EXISTS lyrics_cache (track_id TEXT PRIMARY KEY, plain TEXT, synced TEXT, source TEXT NOT NULL, fetched_at INTEGER NOT NULL)")
        db.exec("CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.exec("CREATE TABLE IF NOT EXISTS recommendation_cache (id INTEGER PRIMARY KEY CHECK (id = 1), refreshed_at INTEGER NOT NULL, payload TEXT NOT NULL)")
        db.exec("CREATE TABLE IF NOT EXISTS scan_folders (path TEXT PRIMARY KEY, added_at INTEGER NOT NULL)")
        db.exec("CREATE TABLE IF NOT EXISTS local_files (path TEXT PRIMARY KEY, mtime INTEGER NOT NULL)")
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS search_history (
                id TEXT PRIMARY KEY,
                query_key TEXT NOT NULL UNIQUE,
                query TEXT NOT NULL,
                searched_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                source_platform TEXT,
                source_import_id TEXT,
                source_event_id TEXT,
                imported_at INTEGER,
                source_result_uris TEXT
            )
            """.trimIndent(),
        )
        db.exec("CREATE TABLE IF NOT EXISTS sync_outbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, operation TEXT NOT NULL, changed_at INTEGER NOT NULL, account_id TEXT, UNIQUE(entity_type, entity_id))")
        db.exec("CREATE TABLE IF NOT EXISTS sync_tombstones (entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, changed_at INTEGER NOT NULL, account_id TEXT, PRIMARY KEY(entity_type, entity_id))")
        db.exec("CREATE TABLE IF NOT EXISTS sync_state (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.exec("CREATE TABLE IF NOT EXISTS sync_cursors (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS import_batches (
                id TEXT PRIMARY KEY,
                source_platform TEXT NOT NULL,
                fingerprint TEXT NOT NULL,
                imported_at INTEGER NOT NULL,
                summary TEXT NOT NULL DEFAULT '',
                playlists_count INTEGER NOT NULL DEFAULT 0,
                tracks_count INTEGER NOT NULL DEFAULT 0,
                likes_count INTEGER NOT NULL DEFAULT 0,
                albums_count INTEGER NOT NULL DEFAULT 0,
                artists_count INTEGER NOT NULL DEFAULT 0,
                history_count INTEGER NOT NULL DEFAULT 0,
                searches_count INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER,
                UNIQUE(source_platform, fingerprint)
            )
            """.trimIndent(),
        )
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS import_records (
                source_platform TEXT NOT NULL,
                source_id TEXT NOT NULL,
                entity_type TEXT NOT NULL,
                local_id TEXT NOT NULL,
                import_id TEXT NOT NULL,
                imported_at INTEGER NOT NULL,
                original_uri TEXT,
                PRIMARY KEY (source_platform, source_id, entity_type)
            )
            """.trimIndent(),
        )
        db.exec(
            """
            CREATE TABLE IF NOT EXISTS spotify_matches (
                source_platform TEXT NOT NULL,
                source_key TEXT NOT NULL,
                video_id TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                artwork_url TEXT,
                confidence REAL NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (source_platform, source_key)
            )
            """.trimIndent(),
        )
        listOf(
            "CREATE INDEX IF NOT EXISTS history_played_at ON history(played_at DESC)",
            "CREATE UNIQUE INDEX IF NOT EXISTS history_sync_id ON history(sync_id)",
            "CREATE INDEX IF NOT EXISTS playlist_position ON playlist_tracks(playlist_id, position)",
            "CREATE INDEX IF NOT EXISTS playlist_plays_played_at ON playlist_plays(played_at DESC)",
            "CREATE INDEX IF NOT EXISTS tracks_local ON tracks(local_path)",
            "CREATE INDEX IF NOT EXISTS search_history_searched ON search_history(searched_at DESC)",
            "CREATE INDEX IF NOT EXISTS sync_outbox_changed ON sync_outbox(changed_at ASC)",
            "CREATE INDEX IF NOT EXISTS sync_tombstones_changed ON sync_tombstones(changed_at ASC)",
            "CREATE INDEX IF NOT EXISTS import_records_local ON import_records(entity_type, local_id)",
            "CREATE INDEX IF NOT EXISTS import_batches_fingerprint ON import_batches(source_platform, fingerprint)",
            "CREATE INDEX IF NOT EXISTS import_batches_deleted ON import_batches(deleted_at)",
        ).forEach(db::exec)
        db.exec("PRAGMA user_version = 5")
    }

    // ------------------------------------------------------------------ tracks

    override suspend fun likedTracks(): List<Track> = withDb {
        db.query(
            "SELECT t.* FROM tracks t JOIN liked_tracks l ON l.track_id = t.id ORDER BY l.added_at DESC",
        ) { it.toTrack() }
    }

    override suspend fun likedIds(): Set<String> = withDb {
        db.query("SELECT track_id FROM liked_tracks") { it.text("track_id") }.filterNotNull().toSet()
    }

    override suspend fun addLikedTrack(track: Track) = withDb {
        db.transaction {
            upsertTrack(track)
            db.run(
                """
                INSERT INTO liked_tracks(track_id, added_at) VALUES(?, ?)
                ON CONFLICT(track_id) DO UPDATE SET added_at = excluded.added_at,
                    source_platform = NULL, source_import_id = NULL, imported_at = NULL,
                    original_source_identifier = NULL
                """.trimIndent(),
                listOf(track.id, currentTimeMillis()),
            )
            enqueueUpsert(SyncEntityType.LIKED_SONG, track.id)
        }
        Unit
    }

    override suspend fun removeLikedTrack(trackId: String) = withDb {
        db.transaction {
            db.run("DELETE FROM liked_tracks WHERE track_id = ?", listOf(trackId))
            enqueueDelete(SyncEntityType.LIKED_SONG, trackId)
        }
        Unit
    }

    // ------------------------------------------------------------------ albums

    override suspend fun likedAlbums(): List<Album> = withDb {
        db.query("SELECT * FROM liked_albums ORDER BY added_at DESC") { it.toAlbum() }
    }

    override suspend fun addLikedAlbum(album: Album) = withDb {
        db.transaction {
            db.run(
                """
                INSERT INTO liked_albums (id, title, artist, artwork_url, year, track_count, genre, artist_id, added_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    title = excluded.title, artist = excluded.artist,
                    artwork_url = COALESCE(excluded.artwork_url, liked_albums.artwork_url),
                    source_platform = NULL, source_import_id = NULL, imported_at = NULL,
                    original_source_identifier = NULL
                """.trimIndent(),
                listOf(
                    album.id, album.title, album.artist, album.artworkUrl, album.year,
                    album.trackCount, album.genre, album.artistId, currentTimeMillis(),
                ),
            )
            enqueueUpsert(SyncEntityType.LIKED_ALBUM, album.id)
        }
        Unit
    }

    override suspend fun removeLikedAlbum(albumId: String) = withDb {
        db.transaction {
            db.run("DELETE FROM liked_albums WHERE id = ?", listOf(albumId))
            enqueueDelete(SyncEntityType.LIKED_ALBUM, albumId)
        }
        Unit
    }

    // ----------------------------------------------------------------- artists

    override suspend fun followedArtists(): List<Artist> = withDb {
        db.query("SELECT * FROM followed_artists ORDER BY added_at DESC") { it.toArtist() }
    }

    override suspend fun addFollowedArtist(artist: Artist) = withDb {
        db.transaction {
            db.run(
                """
                INSERT INTO followed_artists (id, name, image_url, genre, added_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET name = excluded.name,
                    image_url = COALESCE(excluded.image_url, followed_artists.image_url),
                    source_platform = NULL, source_import_id = NULL, imported_at = NULL,
                    original_source_identifier = NULL
                """.trimIndent(),
                listOf(artist.id, artist.name, artist.imageUrl, artist.genre, currentTimeMillis()),
            )
            enqueueUpsert(SyncEntityType.FOLLOWED_ARTIST, artist.id)
        }
        Unit
    }

    override suspend fun removeFollowedArtist(artistId: String) = withDb {
        db.transaction {
            db.run("DELETE FROM followed_artists WHERE id = ?", listOf(artistId))
            enqueueDelete(SyncEntityType.FOLLOWED_ARTIST, artistId)
        }
        Unit
    }

    // --------------------------------------------------------------- playlists

    private val playlistSelect = """
        SELECT p.*, (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count,
            COALESCE(NULLIF(p.cover_url, ''),
                (SELECT COALESCE(NULLIF(t.artwork_url, ''), NULLIF(t.local_path, ''))
                    FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                    WHERE pt.playlist_id = p.id
                      AND COALESCE(NULLIF(t.artwork_url, ''), NULLIF(t.local_path, '')) IS NOT NULL
                    ORDER BY pt.position ASC, pt.entry_id ASC LIMIT 1)) AS artwork_url,
            (SELECT ir.source_platform FROM import_records ir
                WHERE ir.entity_type = 'playlist' AND ir.local_id = p.id
                ORDER BY ir.imported_at DESC LIMIT 1) AS source_platform
        FROM playlists p
    """.trimIndent()

    override suspend fun playlists(): List<Playlist> = withDb {
        db.query("$playlistSelect ORDER BY p.updated_at DESC") { it.toPlaylist() }
    }

    override suspend fun playlist(playlistId: String): Playlist? = withDb {
        db.query("$playlistSelect WHERE p.id = ?", listOf(playlistId)) { it.toPlaylist() }.firstOrNull()
    }

    override suspend fun createPlaylist(name: String): Playlist = withDb {
        val now = currentTimeMillis()
        val playlist = Playlist(id = newUuid(), name = name, description = "", trackCount = 0, createdAt = now)
        db.transaction {
            db.run(
                "INSERT INTO playlists(id, name, description, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
                listOf(playlist.id, playlist.name, playlist.description, now, now),
            )
            enqueueUpsert(SyncEntityType.PLAYLIST, playlist.id)
        }
        playlist
    }

    override suspend fun renamePlaylist(playlistId: String, name: String) = withDb {
        db.transaction {
            db.run(
                "UPDATE playlists SET name = ?, updated_at = ? WHERE id = ?",
                listOf(name, currentTimeMillis(), playlistId),
            )
            enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
        }
        Unit
    }

    override suspend fun setPlaylistDescription(playlistId: String, description: String) = withDb {
        db.transaction {
            db.run(
                "UPDATE playlists SET description = ?, updated_at = ? WHERE id = ?",
                listOf(description, currentTimeMillis(), playlistId),
            )
            enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
        }
        Unit
    }

    override suspend fun setPlaylistCover(playlistId: String, coverUrl: String?) = withDb {
        db.transaction {
            db.run(
                "UPDATE playlists SET cover_url = ?, updated_at = ? WHERE id = ?",
                listOf(coverUrl, currentTimeMillis(), playlistId),
            )
            enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
        }
        Unit
    }

    override suspend fun deletePlaylist(playlistId: String) = withDb {
        db.transaction {
            db.run("DELETE FROM playlist_tracks WHERE playlist_id = ?", listOf(playlistId))
            db.run("DELETE FROM playlist_plays WHERE playlist_id = ?", listOf(playlistId))
            db.run("DELETE FROM playlists WHERE id = ?", listOf(playlistId))
            enqueueDelete(SyncEntityType.PLAYLIST, playlistId)
        }
        Unit
    }

    override suspend fun recordPlaylistPlay(playlistId: String) = withDb {
        val now = currentTimeMillis()
        db.run(
            """
            INSERT INTO playlist_plays(playlist_id, played_at)
            SELECT ?, MAX(?, COALESCE((SELECT MAX(played_at) FROM playlist_plays), 0) + 1)
            WHERE EXISTS (SELECT 1 FROM playlists WHERE id = ?)
            ON CONFLICT(playlist_id) DO UPDATE SET played_at = excluded.played_at
            """.trimIndent(),
            listOf(playlistId, now, playlistId),
        )
        Unit
    }

    override suspend fun recentlyPlayedPlaylists(limit: Int): List<PlayedPlaylist> = withDb {
        db.query(
            """
            SELECT p.*,
                (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count,
                COALESCE(NULLIF(p.cover_url, ''),
                    (SELECT COALESCE(t.artwork_url, t.local_path) FROM playlist_tracks pt
                        JOIN tracks t ON t.id = pt.track_id
                        WHERE pt.playlist_id = p.id AND COALESCE(t.artwork_url, t.local_path) IS NOT NULL
                        ORDER BY pt.position ASC LIMIT 1)) AS artwork_url,
                pp.played_at AS last_played_at
            FROM playlist_plays pp JOIN playlists p ON p.id = pp.playlist_id
            ORDER BY pp.played_at DESC LIMIT ?
            """.trimIndent(),
            listOf(limit.coerceAtLeast(0)),
        ) {
            PlayedPlaylist(playlist = it.toPlaylist(), artworkUrl = it.text("artwork_url"), playedAt = it.long("last_played_at"))
        }
    }

    override suspend fun clearPlaylistPlay(playlistId: String) = withDb {
        db.run("DELETE FROM playlist_plays WHERE playlist_id = ?", listOf(playlistId))
        Unit
    }

    override suspend fun playlistTracks(playlistId: String): List<Track> = withDb {
        db.query(
            """
            SELECT t.* FROM tracks t JOIN playlist_tracks pt ON pt.track_id = t.id
            WHERE pt.playlist_id = ? ORDER BY pt.position ASC
            """.trimIndent(),
            listOf(playlistId),
        ) { it.toTrack() }
    }

    override suspend fun playlistTrackEntries(playlistId: String): List<PlaylistTrackEntry> = withDb {
        db.query(
            """
            SELECT t.*, pt.entry_id AS entry_id, pt.position AS position, pt.added_at AS added_at,
                   pt.source_platform AS source_platform, pt.source_import_id AS source_import_id,
                   pt.imported_at AS imported_at
            FROM tracks t JOIN playlist_tracks pt ON pt.track_id = t.id
            WHERE pt.playlist_id = ? ORDER BY pt.position ASC, pt.entry_id ASC
            """.trimIndent(),
            listOf(playlistId),
        ) { it.toEntry() }
    }

    override suspend fun addToPlaylist(playlistId: String, track: Track): Boolean = withDb {
        db.transaction {
            if (!playlistExists(playlistId)) return@transaction false
            upsertTrack(track)
            val position = db.query(
                "SELECT COALESCE(MAX(position), 0) + 1 AS next FROM playlist_tracks WHERE playlist_id = ?",
                listOf(playlistId),
            ) { it.int("next") }.firstOrNull() ?: 1
            db.run(
                "INSERT INTO playlist_tracks(entry_id, playlist_id, track_id, position, added_at) VALUES (?, ?, ?, ?, ?)",
                listOf(newUuid(), playlistId, track.id, position, currentTimeMillis()),
            )
            touchPlaylist(playlistId)
            enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
            true
        }
    }

    override suspend fun removeFromPlaylist(playlistId: String, trackId: String) = withDb {
        db.transaction {
            db.run(
                "DELETE FROM playlist_tracks WHERE entry_id = (SELECT entry_id FROM playlist_tracks WHERE playlist_id = ? AND track_id = ? ORDER BY position ASC LIMIT 1)",
                listOf(playlistId, trackId),
            )
            touchPlaylist(playlistId)
            enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
        }
        Unit
    }

    override suspend fun removePlaylistEntry(playlistId: String, entryId: String) = withDb {
        db.transaction {
            db.run(
                "DELETE FROM playlist_tracks WHERE playlist_id = ? AND entry_id = ?",
                listOf(playlistId, entryId),
            )
            touchPlaylist(playlistId)
            enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
        }
        Unit
    }

    override suspend fun movePlaylistTrack(playlistId: String, fromIndex: Int, toIndex: Int) = withDb {
        db.transaction {
            val ids = db.query(
                "SELECT entry_id FROM playlist_tracks WHERE playlist_id = ? ORDER BY position ASC, entry_id ASC",
                listOf(playlistId),
            ) { it.text("entry_id") }.filterNotNull()
            if (fromIndex in ids.indices && toIndex in ids.indices && fromIndex != toIndex) {
                val moved = ids.toMutableList()
                val item = moved.removeAt(fromIndex)
                moved.add(toIndex, item)
                moved.forEachIndexed { index, entryId ->
                    db.run(
                        "UPDATE playlist_tracks SET position = ? WHERE playlist_id = ? AND entry_id = ?",
                        listOf(index + 1, playlistId, entryId),
                    )
                }
                touchPlaylist(playlistId)
                enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
            }
        }
        Unit
    }

    private fun playlistExists(playlistId: String): Boolean =
        db.query("SELECT 1 FROM playlists WHERE id = ?", listOf(playlistId)) { true }.isNotEmpty()

    private fun touchPlaylist(playlistId: String) {
        db.run("UPDATE playlists SET updated_at = ? WHERE id = ?", listOf(currentTimeMillis(), playlistId))
    }

    // ----------------------------------------------------------------- history

    override suspend fun recordPlay(track: Track) = withDb {
        insertHistory(track, playedMs = 0, completed = false, skipped = false)
        Unit
    }

    override suspend fun recordSkip(track: Track, playedMs: Long) = withDb {
        insertHistory(track, playedMs = playedMs, completed = false, skipped = true)
        Unit
    }

    override suspend fun recordCompletion(track: Track, playedMs: Long) = withDb {
        insertHistory(track, playedMs = playedMs, completed = true, skipped = false)
        Unit
    }

    private fun insertHistory(track: Track, playedMs: Long, completed: Boolean, skipped: Boolean) {
        db.transaction {
            upsertTrack(track)
            val syncId = newUuid()
            db.run(
                "INSERT INTO history(track_id, played_at, played_ms, completed, skipped, sync_id) VALUES (?, ?, ?, ?, ?, ?)",
                listOf(track.id, currentTimeMillis(), playedMs.coerceAtLeast(0), completed, skipped, syncId),
            )
            db.run(
                """
                DELETE FROM history WHERE source_import_id IS NULL AND id NOT IN
                    (SELECT id FROM history WHERE source_import_id IS NULL ORDER BY played_at DESC LIMIT 5000)
                """.trimIndent(),
            )
            enqueueUpsert(SyncEntityType.HISTORY, syncId)
        }
    }

    override suspend fun skippedTrackIds(limit: Int): List<String> = withDb {
        db.query(
            """
            SELECT track_id FROM history WHERE skipped = 1 AND played_at >= ?
            GROUP BY track_id ORDER BY MAX(played_at) DESC LIMIT ?
            """.trimIndent(),
            listOf(currentTimeMillis() - 14L * 24 * 60 * 60 * 1000, limit),
        ) { it.text("track_id") }.filterNotNull()
    }

    override suspend fun recentlyPlayed(limit: Int): List<Track> = withDb {
        db.query(
            """
            SELECT t.* FROM tracks t JOIN (
                SELECT track_id, MAX(played_at) AS last_played FROM history
                GROUP BY track_id ORDER BY last_played DESC LIMIT ?
            ) recent ON recent.track_id = t.id ORDER BY recent.last_played DESC
            """.trimIndent(),
            listOf(limit),
        ) { it.toTrack() }
    }

    override suspend fun recentHistory(limit: Int): List<PlayedTrack> = withDb {
        db.query(
            """
            SELECT t.*, recent.last_played FROM tracks t JOIN (
                SELECT track_id, MAX(played_at) AS last_played FROM history
                GROUP BY track_id ORDER BY last_played DESC LIMIT ?
            ) recent ON recent.track_id = t.id ORDER BY recent.last_played DESC
            """.trimIndent(),
            listOf(limit),
        ) { PlayedTrack(it.toTrack(), it.long("last_played")) }
    }

    override suspend fun removeTrackHistory(trackId: String) = withDb {
        db.transaction {
            val syncIds = db.query(
                "SELECT sync_id FROM history WHERE track_id = ? AND sync_id IS NOT NULL",
                listOf(trackId),
            ) { it.text("sync_id") }.filterNotNull()
            db.run("DELETE FROM history WHERE track_id = ?", listOf(trackId))
            syncIds.forEach { enqueueDelete(SyncEntityType.HISTORY, it) }
        }
        Unit
    }

    override suspend fun removeAlbumHistory(albumId: String) = withDb {
        db.transaction {
            val syncIds = db.query(
                "SELECT h.sync_id FROM history h JOIN tracks t ON t.id = h.track_id WHERE t.album_id = ? AND h.sync_id IS NOT NULL",
                listOf(albumId),
            ) { it.text("sync_id") }.filterNotNull()
            db.run("DELETE FROM history WHERE track_id IN (SELECT id FROM tracks WHERE album_id = ?)", listOf(albumId))
            syncIds.forEach { enqueueDelete(SyncEntityType.HISTORY, it) }
        }
        Unit
    }

    override suspend fun userActivity(): UserActivitySnapshot = withDb {
        fun count(sql: String): Int = db.query(sql) { it.int("value") }.firstOrNull() ?: 0
        fun countQuery(table: String, where: String = ""): Int =
            count("SELECT COUNT(*) AS value FROM $table${if (where.isBlank()) "" else " WHERE $where"}")

        val aggregate = db.query(
            """
            SELECT COUNT(DISTINCT t.artist) AS artists,
                   COUNT(DISTINCT NULLIF(TRIM(t.genre), '')) AS genres,
                   COALESCE(MIN(h.played_at), 0) AS oldest,
                   COALESCE(MAX(h.played_at), 0) AS newest
            FROM history h JOIN tracks t ON t.id = h.track_id
            """.trimIndent(),
        ) { Triple(it.int("artists"), it.long("oldest"), it.long("newest")) }.firstOrNull()
        val distinctArtists = aggregate?.first ?: 0
        val oldestPlay = aggregate?.second ?: 0L
        val newestPlay = aggregate?.third ?: 0L

        val topArtists = db.query(
            """
            SELECT t.artist AS artist, COUNT(*) AS plays, MAX(NULLIF(t.artist_id, '')) AS artist_id
            FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE TRIM(t.artist) <> '' GROUP BY LOWER(t.artist)
            ORDER BY plays DESC, t.artist ASC LIMIT 5
            """.trimIndent(),
        ) { ArtistAffinity(it.text("artist").orEmpty(), it.int("plays"), it.text("artist_id")) }

        val topAlbums = db.query(
            """
            SELECT t.album_id AS album_id, t.album AS album, t.artist AS artist, COUNT(*) AS plays,
                   MAX(NULLIF(t.artist_id, '')) AS artist_id
            FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE t.source = 'YOUTUBE_MUSIC' AND t.album_id IS NOT NULL AND TRIM(t.album_id) <> ''
            GROUP BY t.album_id ORDER BY plays DESC, t.album ASC LIMIT 5
            """.trimIndent(),
        ) {
            AlbumAffinity(
                albumId = it.text("album_id").orEmpty(),
                title = it.text("album").orEmpty(),
                artist = it.text("artist").orEmpty(),
                plays = it.int("plays"),
                artistId = it.text("artist_id"),
            )
        }

        val topGenres = db.query(
            """
            SELECT t.genre AS genre, COUNT(*) AS plays FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE t.genre IS NOT NULL AND TRIM(t.genre) <> ''
            GROUP BY LOWER(t.genre) ORDER BY plays DESC, t.genre ASC LIMIT 5
            """.trimIndent(),
        ) { GenreAffinity(it.text("genre").orEmpty(), it.int("plays")) }

        val now = currentTimeMillis()
        val day = 86_400_000L
        val spanDays = if (oldestPlay > 0 && newestPlay >= oldestPlay) ((newestPlay - oldestPlay) / day).toInt() else 0

        UserActivitySnapshot(
            playCount = countQuery("history"),
            nativePlayCount = countQuery("history", "source_import_id IS NULL"),
            importedPlayCount = countQuery("history", "source_import_id IS NOT NULL"),
            importedLikedCount = countQuery("liked_tracks", "source_import_id IS NOT NULL"),
            importedPlaylistCount = countQuery("playlists", "source_import_id IS NOT NULL"),
            completionCount = countQuery("history", "completed = 1"),
            skipCount = countQuery("history", "skipped = 1"),
            distinctArtists = distinctArtists,
            distinctGenres = aggregate?.let { distinctGenres() } ?: 0,
            likedTrackCount = countQuery("liked_tracks"),
            likedAlbumCount = countQuery("liked_albums"),
            followedArtistCount = countQuery("followed_artists"),
            playlistCount = countQuery("playlists"),
            localTrackCount = countQuery("tracks", "source = 'LOCAL'"),
            historySpanDays = spanDays,
            daysSinceLastPlay = if (newestPlay > 0) ((now - newestPlay) / day).toInt() else null,
            topArtists = topArtists,
            topAlbums = topAlbums,
            topGenres = topGenres,
        )
    }

    private fun distinctGenres(): Int =
        db.query("SELECT COUNT(DISTINCT NULLIF(TRIM(t.genre), '')) AS value FROM history h JOIN tracks t ON t.id = h.track_id") {
            it.int("value")
        }.firstOrNull() ?: 0

    override suspend fun searchHistory(limit: Int): List<SearchEntry> = withDb {
        db.query(
            "SELECT id, query, searched_at FROM search_history ORDER BY searched_at DESC LIMIT ?",
            listOf(limit),
        ) { SearchEntry(it.text("id").orEmpty(), it.text("query").orEmpty(), it.long("searched_at")) }
    }

    override suspend fun recordSearch(query: String): SearchEntry = withDb {
        val trimmed = query.trim()
        require(trimmed.isNotEmpty()) { "Search query cannot be empty" }
        val key = trimmed.lowercase()
        val now = currentTimeMillis()
        db.transaction {
            val existing = db.query("SELECT id FROM search_history WHERE query_key = ?", listOf(key)) {
                it.text("id")
            }.firstOrNull()
            val id = existing ?: newUuid()
            db.run(
                """
                INSERT INTO search_history(id, query_key, query, searched_at, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(query_key) DO UPDATE SET query = excluded.query, searched_at = excluded.searched_at,
                    updated_at = excluded.updated_at, source_platform = NULL, source_import_id = NULL,
                    source_event_id = NULL, imported_at = NULL, source_result_uris = NULL
                """.trimIndent(),
                listOf(id, key, trimmed, now, now),
            )
            db.run(
                """
                DELETE FROM search_history WHERE source_import_id IS NULL AND id NOT IN
                    (SELECT id FROM search_history WHERE source_import_id IS NULL ORDER BY searched_at DESC LIMIT 50)
                """.trimIndent(),
            )
            enqueueUpsert(SyncEntityType.SEARCH_HISTORY, id)
            SearchEntry(id, trimmed, now)
        }
    }

    override suspend fun recentlyPlayedIds(limit: Int): List<String> = withDb {
        db.query(
            "SELECT track_id FROM history GROUP BY track_id ORDER BY MAX(played_at) DESC LIMIT ?",
            listOf(limit),
        ) { it.text("track_id") }.filterNotNull()
    }

    // ------------------------------------------------------------------ lyrics

    override suspend fun cachedLyrics(trackId: String): CachedLyrics? = withDb {
        db.query(
            "SELECT plain, synced, source FROM lyrics_cache WHERE track_id = ?",
            listOf(trackId),
        ) { CachedLyrics(it.text("plain"), it.text("synced"), it.text("source").orEmpty()) }.firstOrNull()
    }

    override suspend fun putLyrics(trackId: String, plain: String?, synced: String?, source: String) = withDb {
        db.run(
            """
            INSERT INTO lyrics_cache(track_id, plain, synced, source, fetched_at) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(track_id) DO UPDATE SET plain = excluded.plain, synced = excluded.synced,
                source = excluded.source, fetched_at = excluded.fetched_at
            """.trimIndent(),
            listOf(trackId, plain, synced, source, currentTimeMillis()),
        )
        Unit
    }

    // --------------------------------------------------------- recommendations

    override suspend fun recommendationCache(): RecommendationCacheRow? = withDb {
        db.query("SELECT refreshed_at, payload FROM recommendation_cache WHERE id = 1") {
            RecommendationCacheRow(it.long("refreshed_at"), it.text("payload").orEmpty())
        }.firstOrNull()
    }

    override suspend fun saveRecommendationCache(row: RecommendationCacheRow) = withDb {
        db.run(
            """
            INSERT INTO recommendation_cache(id, refreshed_at, payload) VALUES (1, ?, ?)
            ON CONFLICT(id) DO UPDATE SET refreshed_at = excluded.refreshed_at, payload = excluded.payload
            """.trimIndent(),
            listOf(row.refreshedAt, row.payload),
        )
        Unit
    }

    // ---------------------------------------------------------------- settings

    override suspend fun getSetting(key: String): String? = withDb {
        db.query("SELECT value FROM settings WHERE key = ?", listOf(key)) { it.text("value") }.firstOrNull()
    }

    override suspend fun getSettings(keys: List<String>): Map<String, String?> = withDb {
        if (keys.isEmpty()) return@withDb emptyMap()
        val placeholders = keys.joinToString(",") { "?" }
        val values = db.query(
            "SELECT key, value FROM settings WHERE key IN ($placeholders)",
            keys,
        ) { it.text("key") to it.text("value") }.toMap()
        keys.associateWith { values[it] }
    }

    override suspend fun setSetting(key: String, value: String) = withDb {
        db.transaction {
            db.run(
                "INSERT INTO settings(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                listOf(key, value),
            )
            if (key in SYNCED_SETTINGS) {
                putSyncValue("preferences_set", "1")
                enqueueUpsert(SyncEntityType.PREFERENCES, PREFERENCES_ID)
            }
        }
        Unit
    }

    // ------------------------------------------------------------------- local

    override suspend fun scanFolders(): List<String> = withDb {
        db.query("SELECT path FROM scan_folders ORDER BY added_at ASC") { it.text("path") }.filterNotNull()
    }

    override suspend fun addScanFolder(path: String) = withDb {
        db.run(
            "INSERT OR IGNORE INTO scan_folders(path, added_at) VALUES (?, ?)",
            listOf(path, currentTimeMillis()),
        )
        Unit
    }

    override suspend fun removeScanFolder(path: String) = withDb {
        db.run("DELETE FROM scan_folders WHERE path = ?", listOf(path))
        Unit
    }

    override suspend fun localTracks(): List<Track> = withDb {
        db.query(
            """
            SELECT * FROM tracks WHERE source = 'LOCAL'
            ORDER BY artist COLLATE NOCASE ASC, album COLLATE NOCASE ASC, track_number ASC, title COLLATE NOCASE ASC
            """.trimIndent(),
        ) { it.toTrack() }
    }

    override suspend fun localFileState(): Map<String, Long> = withDb {
        db.query("SELECT path, mtime FROM local_files") { it.text("path").orEmpty() to it.long("mtime") }.toMap()
    }

    override suspend fun upsertLocalTracks(tracks: List<Track>, mtimes: Map<String, Long>) = withDb {
        db.transaction {
            tracks.forEach { upsertTrack(it) }
            mtimes.forEach { (path, mtime) ->
                db.run(
                    "INSERT INTO local_files(path, mtime) VALUES (?, ?) ON CONFLICT(path) DO UPDATE SET mtime = excluded.mtime",
                    listOf(path, mtime),
                )
            }
        }
        Unit
    }

    override suspend fun removeLocalTracks(paths: List<String>) = withDb {
        if (paths.isEmpty()) return@withDb
        db.transaction {
            paths.chunked(300).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                db.run("DELETE FROM tracks WHERE local_path IN ($placeholders)", chunk)
                db.run("DELETE FROM local_files WHERE path IN ($placeholders)", chunk)
            }
        }
        Unit
    }

    override suspend fun upsertTracks(tracks: List<Track>) = withDb {
        db.transaction { tracks.forEach { upsertTrack(it) } }
        Unit
    }

    override suspend fun tracksMissingDuration(limit: Int): List<Track> = withDb {
        db.query(
            "SELECT * FROM tracks WHERE duration_ms <= 0 AND source = ? ORDER BY rowid LIMIT ?",
            listOf(MusicSourceId.YOUTUBE_MUSIC.name, limit),
        ) { it.toTrack() }
    }

    // ----------------------------------------------------------------- imports

    override suspend fun importBatchExists(sourcePlatform: String, fingerprint: String): Boolean = withDb {
        db.query(
            "SELECT 1 FROM import_batches WHERE source_platform = ? AND fingerprint = ?",
            listOf(sourcePlatform, fingerprint),
        ) { true }.isNotEmpty()
    }

    override suspend fun importBatchId(sourcePlatform: String, fingerprint: String): String? = withDb {
        db.query(
            "SELECT id FROM import_batches WHERE source_platform = ? AND fingerprint = ?",
            listOf(sourcePlatform, fingerprint),
        ) { it.text("id") }.firstOrNull()
    }

    override suspend fun recordImportBatch(batch: ImportBatchRecord) = withDb {
        db.transaction {
            db.run(
                """
                INSERT INTO import_batches(
                    id, source_platform, fingerprint, imported_at, summary,
                    playlists_count, tracks_count, likes_count, albums_count,
                    artists_count, history_count, searches_count, deleted_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL)
                ON CONFLICT(source_platform, fingerprint) DO UPDATE SET
                    id = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.id ELSE import_batches.id END,
                    imported_at = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.imported_at ELSE import_batches.imported_at END,
                    summary = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.summary ELSE import_batches.summary END,
                    playlists_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.playlists_count ELSE MAX(import_batches.playlists_count, excluded.playlists_count) END,
                    tracks_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.tracks_count ELSE MAX(import_batches.tracks_count, excluded.tracks_count) END,
                    likes_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.likes_count ELSE MAX(import_batches.likes_count, excluded.likes_count) END,
                    albums_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.albums_count ELSE MAX(import_batches.albums_count, excluded.albums_count) END,
                    artists_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.artists_count ELSE MAX(import_batches.artists_count, excluded.artists_count) END,
                    history_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.history_count ELSE MAX(import_batches.history_count, excluded.history_count) END,
                    searches_count = CASE WHEN import_batches.deleted_at IS NOT NULL THEN excluded.searches_count ELSE MAX(import_batches.searches_count, excluded.searches_count) END,
                    deleted_at = NULL
                """.trimIndent(),
                listOf(
                    batch.importId, batch.sourcePlatform, batch.fingerprint, batch.importedAt, batch.summary,
                    batch.playlists, batch.tracks, batch.likes, batch.albums, batch.artists, batch.history, batch.searches,
                ),
            )
            val actualId = db.query(
                "SELECT id FROM import_batches WHERE source_platform = ? AND fingerprint = ?",
                listOf(batch.sourcePlatform, batch.fingerprint),
            ) { it.text("id") }.firstOrNull() ?: batch.importId
            enqueueUpsert(SyncEntityType.IMPORT_BATCH, actualId)
        }
        Unit
    }

    override suspend fun savedMatches(sourcePlatform: String, keys: List<String>): Map<String, SavedMatch> = withDb {
        val result = mutableMapOf<String, SavedMatch>()
        keys.distinct().chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            db.query(
                "SELECT * FROM spotify_matches WHERE source_platform = ? AND source_key IN ($placeholders)",
                listOf(sourcePlatform) + chunk,
            ) {
                val saved = SavedMatch(
                    sourceKey = it.text("source_key").orEmpty(),
                    track = Track(
                        id = it.text("video_id").orEmpty(),
                        title = it.text("title").orEmpty(),
                        artist = it.text("artist").orEmpty(),
                        album = it.text("album").orEmpty(),
                        durationMs = it.long("duration_ms"),
                        artworkUrl = it.text("artwork_url"),
                        source = MusicSourceId.YOUTUBE_MUSIC,
                    ),
                    confidence = it.double("confidence").toFloat(),
                    note = it.text("note").orEmpty(),
                )
                result[saved.sourceKey] = saved
            }
        }
        result
    }

    override suspend fun saveMatches(sourcePlatform: String, matches: List<SavedMatch>) = withDb {
        if (matches.isNotEmpty()) {
            db.transaction {
                val now = currentTimeMillis()
                matches.forEach { match ->
                    db.run(
                        """
                        INSERT INTO spotify_matches(
                            source_platform, source_key, video_id, title, artist, album,
                            duration_ms, artwork_url, confidence, note, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(source_platform, source_key) DO UPDATE SET
                            video_id = excluded.video_id, title = excluded.title, artist = excluded.artist,
                            album = excluded.album, duration_ms = excluded.duration_ms,
                            artwork_url = excluded.artwork_url, confidence = excluded.confidence,
                            note = excluded.note, updated_at = excluded.updated_at
                        """.trimIndent(),
                        listOf(
                            sourcePlatform, match.sourceKey, match.track.id, match.track.title,
                            match.track.artist, match.track.album, match.track.durationMs,
                            match.track.artworkUrl, match.confidence, match.note, now,
                        ),
                    )
                }
            }
        }
        Unit
    }

    override suspend fun importHistory(limit: Int): List<ImportHistoryItem> = withDb {
        db.query("SELECT * FROM import_batches ORDER BY imported_at DESC LIMIT ?", listOf(limit.coerceIn(1, 200))) { row ->
            val batch = ImportBatchRecord(
                importId = row.text("id").orEmpty(),
                sourcePlatform = row.text("source_platform").orEmpty(),
                fingerprint = row.text("fingerprint").orEmpty(),
                importedAt = row.long("imported_at"),
                summary = row.text("summary").orEmpty(),
                playlists = row.int("playlists_count"),
                tracks = row.int("tracks_count"),
                likes = row.int("likes_count"),
                albums = row.int("albums_count"),
                artists = row.int("artists_count"),
                history = row.int("history_count"),
                searches = row.int("searches_count"),
            )
            val undone = !row.isNull("deleted_at")
            fun owned(table: String, key: String): Boolean =
                db.query("SELECT 1 FROM $table WHERE $key = ? LIMIT 1", listOf(batch.importId)) { true }.isNotEmpty()
            val canUndo = !undone && (
                owned("playlists", "source_import_id") ||
                    owned("playlist_tracks", "source_import_id") ||
                    owned("liked_tracks", "source_import_id") ||
                    owned("liked_albums", "source_import_id") ||
                    owned("followed_artists", "source_import_id") ||
                    owned("history", "source_import_id") ||
                    owned("search_history", "source_import_id") ||
                    owned("import_records", "import_id")
                )
            ImportHistoryItem(batch, canUndo, undone)
        }
    }

    override suspend fun createImportedPlaylist(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        name: String,
        description: String,
        tracks: List<Track>,
    ): ImportedPlaylistResult = withDb {
        db.transaction {
            val existing = importRecord(sourcePlatform, sourceId, "playlist")
            val existingStillExists = existing != null &&
                db.query("SELECT 1 FROM playlists WHERE id = ?", listOf(existing)) { true }.isNotEmpty()
            if (existing != null && existingStillExists) {
                ImportedPlaylistResult(existing, alreadyImported = true, tracksAdded = 0, duplicatesSkipped = 0)
            } else {
                if (existing != null) {
                    db.run(
                        "DELETE FROM import_records WHERE source_platform = ? AND (source_id = ? OR source_id LIKE ?)",
                        listOf(sourcePlatform, sourceId, "$sourceId#%"),
                    )
                }
                val playlistId = newUuid()
                val now = currentTimeMillis()
                db.run(
                    "INSERT INTO playlists(id, name, description, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
                    listOf(playlistId, name.ifBlank { "Imported playlist" }, description, now, now),
                )
                var added = 0
                tracks.forEachIndexed { index, track ->
                    upsertTrack(track)
                    val entryId = newUuid()
                    db.run(
                        """
                        INSERT INTO playlist_tracks(
                            entry_id, playlist_id, track_id, position, added_at,
                            source_platform, source_import_id, imported_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent(),
                        listOf(entryId, playlistId, track.id, index + 1, now, sourcePlatform, importId, now),
                    )
                    added++
                    recordImport(sourcePlatform, "$sourceId#${index + 1}", "playlist_entry", entryId, importId, track.id)
                }
                recordImport(sourcePlatform, sourceId, "playlist", playlistId, importId, sourceId)
                db.run(
                    "UPDATE playlists SET source_platform = ?, source_import_id = ?, imported_at = ?, original_source_identifier = ? WHERE id = ?",
                    listOf(sourcePlatform, importId, now, sourceId, playlistId),
                )
                enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
                ImportedPlaylistResult(playlistId, false, added, 0)
            }
        }
    }

    override suspend fun addImportedLike(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        track: Track,
    ): Boolean = withDb {
        db.transaction {
            if (importRecord(sourcePlatform, sourceId, "liked_track") != null) return@transaction false
            val existed = db.query("SELECT 1 FROM liked_tracks WHERE track_id = ?", listOf(track.id)) { true }.isNotEmpty()
            if (existed) return@transaction false
            upsertTrack(track)
            val now = currentTimeMillis()
            db.run(
                "INSERT INTO liked_tracks(track_id, added_at, source_platform, source_import_id, imported_at, original_source_identifier) VALUES(?, ?, ?, ?, ?, ?)",
                listOf(track.id, now, sourcePlatform, importId, now, sourceId),
            )
            recordImport(sourcePlatform, sourceId, "liked_track", track.id, importId, sourceId)
            enqueueUpsert(SyncEntityType.LIKED_SONG, track.id)
            true
        }
    }

    override suspend fun addImportedAlbum(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        album: Album,
    ): Boolean = withDb {
        db.transaction {
            if (importRecord(sourcePlatform, sourceId, "liked_album") != null) return@transaction false
            val existed = db.query("SELECT 1 FROM liked_albums WHERE id = ?", listOf(album.id)) { true }.isNotEmpty()
            if (existed) return@transaction false
            val now = currentTimeMillis()
            db.run(
                """
                INSERT INTO liked_albums(
                    id, title, artist, artwork_url, year, track_count, genre, artist_id, added_at,
                    source_platform, source_import_id, imported_at, original_source_identifier
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                listOf(
                    album.id, album.title, album.artist, album.artworkUrl, album.year,
                    album.trackCount, album.genre, album.artistId, now,
                    sourcePlatform, importId, now, sourceId,
                ),
            )
            recordImport(sourcePlatform, sourceId, "liked_album", album.id, importId, sourceId)
            enqueueUpsert(SyncEntityType.LIKED_ALBUM, album.id)
            true
        }
    }

    override suspend fun addImportedArtist(
        sourcePlatform: String,
        sourceId: String,
        importId: String,
        artist: Artist,
    ): Boolean = withDb {
        db.transaction {
            if (importRecord(sourcePlatform, sourceId, "followed_artist") != null) return@transaction false
            val existed = db.query("SELECT 1 FROM followed_artists WHERE id = ?", listOf(artist.id)) { true }.isNotEmpty()
            if (existed) return@transaction false
            val now = currentTimeMillis()
            db.run(
                """
                INSERT INTO followed_artists(
                    id, name, image_url, genre, added_at,
                    source_platform, source_import_id, imported_at, original_source_identifier
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                listOf(artist.id, artist.name, artist.imageUrl, artist.genre, now, sourcePlatform, importId, now, sourceId),
            )
            recordImport(sourcePlatform, sourceId, "followed_artist", artist.id, importId, sourceId)
            enqueueUpsert(SyncEntityType.FOLLOWED_ARTIST, artist.id)
            true
        }
    }

    override suspend fun addImportedHistory(
        sourcePlatform: String,
        importId: String,
        rows: List<HistoryImportRow>,
    ): Pair<Int, Int> = withDb {
        db.transaction {
            var added = 0
            rows.forEach { row ->
                upsertTrack(row.track)
                val eventId = row.event.sourceEventId?.takeIf { it.isNotBlank() } ?: row.event.sourceKey
                val syncId = stableUuid("$sourcePlatform-history|$eventId")
                val inserted = db.run(
                    """
                    INSERT OR IGNORE INTO history(
                        track_id, played_at, played_ms, completed, skipped, sync_id,
                        source_import_id, source_uri, source_event_key,
                        source_start_reason, source_end_reason, source_shuffle, source_device,
                        source_platform, source_event_id, imported_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    listOf(
                        row.track.id, row.event.timestampMs, row.event.playedMs.coerceAtLeast(0),
                        row.event.completed, row.event.skipped, syncId, importId,
                        row.event.track.spotifyUri, row.event.sourceKey, row.event.reasonStart,
                        row.event.reasonEnd, row.event.shuffle?.toString(), row.event.platform,
                        sourcePlatform, eventId, currentTimeMillis(),
                    ),
                ) > 0
                if (inserted) {
                    added++
                    enqueueUpsert(SyncEntityType.HISTORY, syncId)
                }
            }
            added to (rows.size - added)
        }
    }

    override suspend fun addImportedSearches(
        sourcePlatform: String,
        importId: String,
        rows: List<SearchImportRow>,
    ): Int = withDb {
        db.transaction {
            var added = 0
            rows.forEach { row ->
                val search = row.search
                val trimmed = search.query.trim()
                if (trimmed.isEmpty()) return@forEach
                val id = stableUuid("$sourcePlatform-search|${search.sourceKey}")
                val inserted = db.run(
                    """
                    INSERT OR IGNORE INTO search_history(
                        id, query_key, query, searched_at, updated_at, source_import_id,
                        source_platform, source_result_uris, source_event_id, imported_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    listOf(
                        id, trimmed.lowercase(), trimmed,
                        search.timestampMs.takeIf { it > 0 } ?: currentTimeMillis(),
                        currentTimeMillis(), importId, sourcePlatform,
                        search.resultUris.takeIf { it.isNotEmpty() }?.joinToString("\n"),
                        search.sourceKey, currentTimeMillis(),
                    ),
                ) > 0
                if (inserted) {
                    added++
                    enqueueUpsert(SyncEntityType.SEARCH_HISTORY, id)
                }
            }
            added
        }
    }

    private fun importRecord(platform: String, sourceId: String, entity: String): String? =
        db.query(
            "SELECT local_id FROM import_records WHERE source_platform = ? AND source_id = ? AND entity_type = ?",
            listOf(platform, sourceId, entity),
        ) { it.text("local_id") }.firstOrNull()

    private fun recordImport(
        platform: String,
        sourceId: String,
        entity: String,
        localId: String,
        importId: String,
        originalUri: String?,
    ) {
        db.run(
            """
            INSERT INTO import_records(source_platform, source_id, entity_type, local_id, import_id, imported_at, original_uri)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_platform, source_id, entity_type) DO UPDATE SET
                local_id = excluded.local_id, import_id = excluded.import_id, imported_at = excluded.imported_at
            """.trimIndent(),
            listOf(platform, sourceId, entity, localId, importId, currentTimeMillis(), originalUri),
        )
    }

    override suspend fun undoImport(importId: String): UndoImportResult = withDb {
        db.transaction {
            var playlists = 0
            var tracks = 0
            var likes = 0
            var albums = 0
            var artists = 0
            var history = 0
            var searches = 0

            val entryIds = mutableSetOf<String>()
            db.query("SELECT entry_id FROM playlist_tracks WHERE source_import_id = ?", listOf(importId)) {
                it.text("entry_id")
            }.filterNotNull().forEach(entryIds::add)
            db.query(
                "SELECT local_id FROM import_records WHERE import_id = ? AND entity_type = 'playlist_entry'",
                listOf(importId),
            ) { it.text("local_id") }.filterNotNull().forEach(entryIds::add)
            db.query(
                """
                SELECT pt.entry_id FROM playlist_tracks pt
                JOIN import_records ir ON ir.local_id = pt.playlist_id AND ir.entity_type = 'playlist'
                WHERE ir.import_id = ? AND pt.source_import_id IS NULL AND pt.added_at <= ir.imported_at
                """.trimIndent(),
                listOf(importId),
            ) { it.text("entry_id") }.filterNotNull().forEach(entryIds::add)

            val playlistsWithEntries = mutableSetOf<String>()
            entryIds.forEach { entryId ->
                val playlistId = db.query("SELECT playlist_id FROM playlist_tracks WHERE entry_id = ?", listOf(entryId)) {
                    it.text("playlist_id")
                }.firstOrNull() ?: return@forEach
                tracks += db.run("DELETE FROM playlist_tracks WHERE entry_id = ?", listOf(entryId))
                playlistsWithEntries += playlistId
            }

            val importedPlaylistIds = mutableSetOf<String>()
            db.query("SELECT local_id FROM import_records WHERE import_id = ? AND entity_type = 'playlist'", listOf(importId)) {
                it.text("local_id")
            }.filterNotNull().forEach(importedPlaylistIds::add)
            db.query("SELECT id FROM playlists WHERE source_import_id = ?", listOf(importId)) {
                it.text("id")
            }.filterNotNull().forEach(importedPlaylistIds::add)

            importedPlaylistIds.forEach { playlistId ->
                val remaining = db.query(
                    "SELECT COUNT(*) AS value FROM playlist_tracks WHERE playlist_id = ?",
                    listOf(playlistId),
                ) { it.int("value") }.firstOrNull() ?: 0
                if (remaining == 0) {
                    db.run("DELETE FROM playlist_tracks WHERE playlist_id = ?", listOf(playlistId))
                    db.run("DELETE FROM playlist_plays WHERE playlist_id = ?", listOf(playlistId))
                    playlists += db.run("DELETE FROM playlists WHERE id = ?", listOf(playlistId))
                    enqueueDelete(SyncEntityType.PLAYLIST, playlistId)
                } else if (playlistId in playlistsWithEntries) {
                    touchPlaylist(playlistId)
                    enqueueUpsert(SyncEntityType.PLAYLIST, playlistId)
                }
            }

            fun removeImported(entity: String, table: String, key: String, sync: SyncEntityType): Int {
                val legacyTimes = mutableMapOf<String, Long>()
                db.query(
                    "SELECT local_id, imported_at FROM import_records WHERE import_id = ? AND entity_type = ?",
                    listOf(importId, entity),
                ) { it.text("local_id").orEmpty() to it.long("imported_at") }.forEach { (id, at) -> legacyTimes[id] = at }
                db.query("SELECT $key AS key FROM $table WHERE source_import_id = ?", listOf(importId)) {
                    it.text("key")
                }.filterNotNull().forEach { if (!legacyTimes.containsKey(it)) legacyTimes[it] = 0L }
                var removed = 0
                legacyTimes.forEach { (id, recordTime) ->
                    val deleted = if (recordTime > 0) {
                        db.run(
                            "DELETE FROM $table WHERE $key = ? AND (source_import_id = ? OR (source_import_id IS NULL AND added_at <= ?))",
                            listOf(id, importId, recordTime),
                        )
                    } else {
                        db.run("DELETE FROM $table WHERE $key = ? AND source_import_id = ?", listOf(id, importId))
                    }
                    if (deleted > 0) {
                        removed += deleted
                        enqueueDelete(sync, id)
                    }
                }
                return removed
            }
            likes = removeImported("liked_track", "liked_tracks", "track_id", SyncEntityType.LIKED_SONG)
            albums = removeImported("liked_album", "liked_albums", "id", SyncEntityType.LIKED_ALBUM)
            artists = removeImported("followed_artist", "followed_artists", "id", SyncEntityType.FOLLOWED_ARTIST)

            db.query("SELECT sync_id FROM history WHERE source_import_id = ?", listOf(importId)) { it.text("sync_id") }
                .filterNotNull()
                .forEach { enqueueDelete(SyncEntityType.HISTORY, it) }
            history = db.run("DELETE FROM history WHERE source_import_id = ?", listOf(importId))

            db.query("SELECT id FROM search_history WHERE source_import_id = ?", listOf(importId)) { it.text("id") }
                .filterNotNull()
                .forEach { enqueueDelete(SyncEntityType.SEARCH_HISTORY, it) }
            searches = db.run("DELETE FROM search_history WHERE source_import_id = ?", listOf(importId))

            db.run("DELETE FROM import_records WHERE import_id = ?", listOf(importId))
            db.run("UPDATE import_batches SET deleted_at = ? WHERE id = ?", listOf(currentTimeMillis(), importId))
            enqueueDelete(SyncEntityType.IMPORT_BATCH, importId)
            UndoImportResult(playlists, tracks, likes, albums, artists, history, searches)
        }
    }

    // -------------------------------------------------------------------- sync

    override suspend fun deviceId(): String = withDb {
        syncValue("device_id") ?: newUuid().also { putSyncValue("device_id", it) }
    }

    override suspend fun activeAccountId(): String? = withDb { syncValue("account_id") }

    override suspend fun activeAccountEmail(): String? = withDb { syncValue("account_email") }

    override suspend fun associateAccount(accountId: String, email: String): Boolean = withDb {
        db.transaction {
            val existing = syncValue("account_id")
            if (existing != null && existing != accountId) {
                false
            } else {
                putSyncValue("account_id", accountId)
                putSyncValue("account_email", email)
                db.run("UPDATE sync_outbox SET account_id = ? WHERE account_id IS NULL", listOf(accountId))
                db.run("UPDATE sync_tombstones SET account_id = ? WHERE account_id IS NULL", listOf(accountId))
                true
            }
        }
    }

    override suspend fun bootstrapAccount(accountId: String, includeSearchHistory: Boolean) = withDb {
        db.transaction {
            val key = "bootstrap:$accountId"
            if (syncValue(key) == "1") return@transaction
            val now = currentTimeMillis()
            db.query("SELECT id FROM playlists") { it.text("id") }.filterNotNull()
                .forEach { enqueueUpsert(SyncEntityType.PLAYLIST, it, now) }
            db.query(
                "SELECT l.track_id AS id FROM liked_tracks l JOIN tracks t ON t.id = l.track_id WHERE t.source NOT IN ('LOCAL','ARCHIVED')",
            ) { it.text("id") }.filterNotNull().forEach { enqueueUpsert(SyncEntityType.LIKED_SONG, it, now) }
            db.query("SELECT id FROM followed_artists") { it.text("id") }.filterNotNull()
                .forEach { enqueueUpsert(SyncEntityType.FOLLOWED_ARTIST, it, now) }
            db.query("SELECT id FROM liked_albums") { it.text("id") }.filterNotNull()
                .forEach { enqueueUpsert(SyncEntityType.LIKED_ALBUM, it, now) }
            db.query("SELECT id FROM import_batches WHERE deleted_at IS NULL") { it.text("id") }.filterNotNull()
                .forEach { enqueueUpsert(SyncEntityType.IMPORT_BATCH, it, now) }
            db.query(
                """
                SELECT h.sync_id AS id FROM history h JOIN tracks t ON t.id = h.track_id
                WHERE h.sync_id IS NOT NULL AND t.source NOT IN ('LOCAL','ARCHIVED')
                """.trimIndent(),
            ) { it.text("id") }.filterNotNull().forEach { enqueueUpsert(SyncEntityType.HISTORY, it, now) }
            if (includeSearchHistory) {
                db.query("SELECT id FROM search_history") { it.text("id") }.filterNotNull()
                    .forEach { enqueueUpsert(SyncEntityType.SEARCH_HISTORY, it, now) }
            }
            if (syncValue("preferences_set") == "1") {
                enqueueUpsert(SyncEntityType.PREFERENCES, PREFERENCES_ID, now)
            }
            putSyncValue(key, "1")
        }
        Unit
    }

    override suspend fun pendingChanges(limit: Int, excludeSearchHistory: Boolean): List<PendingChange> = withDb {
        db.query(
            """
            SELECT entity_type, entity_id, operation, changed_at, account_id FROM sync_outbox
            WHERE (? = 0 OR entity_type <> 'search_history')
            ORDER BY changed_at ASC, seq ASC LIMIT ?
            """.trimIndent(),
            listOf(if (excludeSearchHistory) 1 else 0, limit),
        ) {
            val type = SyncEntityType.fromWire(it.text("entity_type").orEmpty()) ?: return@query null
            val operation = if (it.text("operation") == SyncOperation.DELETE.wire) SyncOperation.DELETE else SyncOperation.UPSERT
            PendingChange(type, it.text("entity_id").orEmpty(), operation, it.long("changed_at"), it.text("account_id"))
        }.filterNotNull()
    }

    override suspend fun clearPending(change: PendingChange) = withDb {
        db.run(
            "DELETE FROM sync_outbox WHERE entity_type = ? AND entity_id = ? AND changed_at = ?",
            listOf(change.entityType.wire, change.entityId, change.changedAt),
        )
        Unit
    }

    override suspend fun pendingTombstones(limit: Int): List<SyncTombstone> = withDb {
        db.query(
            "SELECT entity_type, entity_id, changed_at, account_id FROM sync_tombstones ORDER BY changed_at ASC LIMIT ?",
            listOf(limit),
        ) {
            val type = SyncEntityType.fromWire(it.text("entity_type").orEmpty()) ?: return@query null
            SyncTombstone(type, it.text("entity_id").orEmpty(), it.long("changed_at"), it.text("account_id"))
        }.filterNotNull()
    }

    override suspend fun clearTombstone(tombstone: SyncTombstone) = withDb {
        db.run(
            "DELETE FROM sync_tombstones WHERE entity_type = ? AND entity_id = ? AND changed_at = ?",
            listOf(tombstone.entityType.wire, tombstone.entityId, tombstone.changedAt),
        )
        Unit
    }

    override suspend fun pendingFor(entityType: SyncEntityType, entityId: String): Boolean = withDb {
        db.query(
            "SELECT 1 AS found FROM sync_outbox WHERE entity_type = ? AND entity_id = ? UNION SELECT 1 FROM sync_tombstones WHERE entity_type = ? AND entity_id = ?",
            listOf(entityType.wire, entityId, entityType.wire, entityId),
        ) { true }.isNotEmpty()
    }

    override suspend fun pendingCount(excludeSearchHistory: Boolean): Int = withDb {
        db.query(
            "SELECT COUNT(*) AS value FROM sync_outbox WHERE (? = 0 OR entity_type <> 'search_history')",
            listOf(if (excludeSearchHistory) 1 else 0),
        ) { it.int("value") }.firstOrNull() ?: 0
    }

    override suspend fun playlistForSync(playlistId: String): SyncedPlaylist? = withDb {
        val playlist = db.query(
            """
            SELECT p.*, (SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlist_id = p.id) AS track_count
            FROM playlists p WHERE p.id = ?
            """.trimIndent(),
            listOf(playlistId),
        ) { it.toPlaylist() }.firstOrNull() ?: return@withDb null
        val entries = db.query(
            """
            SELECT t.*, pt.entry_id AS entry_id, pt.position AS position, pt.added_at AS added_at,
                   pt.source_platform AS source_platform, pt.source_import_id AS source_import_id,
                   pt.imported_at AS imported_at
            FROM tracks t JOIN playlist_tracks pt ON pt.track_id = t.id
            WHERE pt.playlist_id = ? AND t.source NOT IN ('LOCAL','ARCHIVED')
            ORDER BY pt.position ASC, pt.entry_id ASC
            """.trimIndent(),
            listOf(playlistId),
        ) { it.toEntry() }
        SyncedPlaylist(playlist, entries, provenance = playlistProvenance(playlistId))
    }

    override suspend fun likeForSync(trackId: String): SyncedLike? = withDb {
        db.query(
            """
            SELECT t.*, l.added_at AS added_at, l.source_platform AS source_platform,
                   l.source_import_id AS source_import_id, l.imported_at AS imported_at,
                   l.original_source_identifier AS original_source_identifier
            FROM liked_tracks l JOIN tracks t ON t.id = l.track_id
            WHERE l.track_id = ? AND t.source NOT IN ('LOCAL','ARCHIVED')
            """.trimIndent(),
            listOf(trackId),
        ) { SyncedLike(it.toTrack(), it.long("added_at"), provenance = it.provenance()) }.firstOrNull()
    }

    override suspend fun albumForSync(albumId: String): SyncedAlbum? = withDb {
        db.query("SELECT * FROM liked_albums WHERE id = ?", listOf(albumId)) {
            SyncedAlbum(it.toAlbum(), it.long("added_at"), provenance = it.provenance())
        }.firstOrNull()
    }

    override suspend fun importBatchForSync(importId: String): SyncedImportBatch? = withDb {
        db.query("SELECT * FROM import_batches WHERE id = ? AND deleted_at IS NULL", listOf(importId)) {
            SyncedImportBatch(
                id = it.text("id").orEmpty(),
                sourcePlatform = it.text("source_platform").orEmpty(),
                fingerprint = it.text("fingerprint").orEmpty(),
                importedAt = it.long("imported_at"),
                summary = it.text("summary").orEmpty().substringBefore('\n'),
                playlists = it.int("playlists_count"),
                tracks = it.int("tracks_count"),
                likes = it.int("likes_count"),
                albums = it.int("albums_count"),
                artists = it.int("artists_count"),
                history = it.int("history_count"),
                searches = it.int("searches_count"),
            )
        }.firstOrNull()
    }

    override suspend fun followForSync(artistId: String): SyncedFollow? = withDb {
        db.query("SELECT * FROM followed_artists WHERE id = ?", listOf(artistId)) {
            SyncedFollow(it.toArtist(), it.long("added_at"), provenance = it.provenance())
        }.firstOrNull()
    }

    override suspend fun historyForSync(syncId: String): SyncedHistory? = withDb {
        db.query(
            """
            SELECT t.*, h.sync_id AS sync_id, h.played_at AS played_at, h.played_ms AS played_ms,
                   h.completed AS completed, h.skipped AS skipped, h.source_platform AS source_platform,
                   h.source_import_id AS source_import_id, h.imported_at AS imported_at,
                   h.source_event_id AS source_event_id, h.source_uri AS original_source_identifier
            FROM history h JOIN tracks t ON t.id = h.track_id
            WHERE h.sync_id = ? AND t.source NOT IN ('LOCAL','ARCHIVED')
            """.trimIndent(),
            listOf(syncId),
        ) {
            SyncedHistory(
                syncId = syncId,
                track = it.toTrack(),
                playedAt = it.long("played_at"),
                playedMs = it.long("played_ms"),
                completed = it.int("completed") == 1,
                skipped = it.int("skipped") == 1,
                provenance = it.provenance(),
            )
        }.firstOrNull()
    }

    override suspend fun searchForSync(id: String): SyncedSearch? = withDb {
        db.query("SELECT * FROM search_history WHERE id = ?", listOf(id)) {
            SyncedSearch(
                id = it.text("id").orEmpty(),
                queryKey = it.text("query_key").orEmpty(),
                query = it.text("query").orEmpty(),
                searchedAt = it.long("searched_at"),
                provenance = it.provenance(),
            )
        }.firstOrNull()
    }

    override suspend fun preferencesForSync(): SyncedPreferences = withDb {
        SyncedPreferences(
            market = settingValue("market") ?: "IN",
            autoplayEnabled = settingValue("autoplayEnabled")?.toBooleanStrictOrNull() ?: true,
            syncSearchHistory = settingValue("syncSearchHistory")?.toBooleanStrictOrNull() ?: false,
            pinnedPlaylistIds = settingValue("pinnedPlaylistIds")
                ?.split('\n')?.filter { it.isNotBlank() }?.toSet().orEmpty(),
            updatedAt = currentTimeMillis(),
        )
    }

    override suspend fun applyRemotePlaylist(sync: SyncedPlaylist) = withDb {
        db.transaction {
            val now = currentTimeMillis()
            db.run(
                """
                INSERT INTO playlists(id, name, description, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET name = excluded.name, description = excluded.description,
                    updated_at = excluded.updated_at
                """.trimIndent(),
                listOf(
                    sync.playlist.id, sync.playlist.name, sync.playlist.description,
                    sync.playlist.createdAt.takeIf { it > 0 } ?: now, now,
                ),
            )
            sync.entries.forEach { upsertTrack(it.track.copy(localPath = null)) }

            val localOnly = db.query(
                """
                SELECT t.*, pt.entry_id AS entry_id, pt.position AS position, pt.added_at AS added_at,
                       pt.source_platform AS source_platform, pt.source_import_id AS source_import_id,
                       pt.imported_at AS imported_at
                FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                WHERE pt.playlist_id = ? AND t.source IN ('LOCAL','ARCHIVED')
                ORDER BY pt.position ASC, pt.entry_id ASC
                """.trimIndent(),
                listOf(sync.playlist.id),
            ) { it.toEntry() }
            db.run(
                "DELETE FROM playlist_tracks WHERE playlist_id = ? AND track_id NOT IN (SELECT id FROM tracks WHERE source IN ('LOCAL','ARCHIVED'))",
                listOf(sync.playlist.id),
            )
            sync.entries.forEachIndexed { index, entry ->
                db.run(
                    """
                    INSERT INTO playlist_tracks(
                        entry_id, playlist_id, track_id, position, added_at,
                        source_platform, source_import_id, imported_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    listOf(
                        entry.entryId.ifBlank { newUuid() }, sync.playlist.id, entry.track.id, index + 1,
                        entry.addedAt.takeIf { it > 0 } ?: now, entry.sourcePlatform,
                        entry.sourceImportId, entry.importedAt,
                    ),
                )
            }
            localOnly.forEachIndexed { index, entry ->
                db.run(
                    "UPDATE playlist_tracks SET position = ? WHERE playlist_id = ? AND entry_id = ?",
                    listOf(sync.entries.size + index + 1, sync.playlist.id, entry.entryId),
                )
            }
            applyProvenanceToPlaylist(sync.playlist.id, sync.provenance)
        }
        Unit
    }

    override suspend fun applyRemotePlaylistDelete(playlistId: String) = withDb {
        db.transaction {
            db.run("DELETE FROM playlist_tracks WHERE playlist_id = ?", listOf(playlistId))
            db.run("DELETE FROM playlist_plays WHERE playlist_id = ?", listOf(playlistId))
            db.run("DELETE FROM playlists WHERE id = ?", listOf(playlistId))
        }
        Unit
    }

    override suspend fun applyRemoteLike(sync: SyncedLike) = withDb {
        db.transaction {
            if (sync.deletedAt != null) {
                db.run("DELETE FROM liked_tracks WHERE track_id = ?", listOf(sync.track.id))
            } else {
                upsertTrack(sync.track.copy(localPath = null, streamUrl = null))
                db.run(
                    """
                    INSERT INTO liked_tracks(
                        track_id, added_at, source_platform, source_import_id, imported_at, original_source_identifier
                    ) VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(track_id) DO UPDATE SET added_at = MIN(liked_tracks.added_at, excluded.added_at),
                        source_platform = excluded.source_platform, source_import_id = excluded.source_import_id,
                        imported_at = excluded.imported_at, original_source_identifier = excluded.original_source_identifier
                    """.trimIndent(),
                    listOf(
                        sync.track.id, sync.addedAt, sync.provenance?.sourcePlatform,
                        sync.provenance?.sourceImportId, sync.provenance?.importedAt,
                        sync.provenance?.originalSourceIdentifier,
                    ),
                )
            }
        }
        Unit
    }

    override suspend fun applyRemoteFollow(sync: SyncedFollow) = withDb {
        db.transaction {
            if (sync.deletedAt != null) {
                db.run("DELETE FROM followed_artists WHERE id = ?", listOf(sync.artist.id))
            } else {
                db.run(
                    """
                    INSERT INTO followed_artists(
                        id, name, image_url, genre, added_at,
                        source_platform, source_import_id, imported_at, original_source_identifier
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET name = excluded.name,
                        image_url = COALESCE(excluded.image_url, followed_artists.image_url),
                        genre = COALESCE(excluded.genre, followed_artists.genre),
                        source_platform = excluded.source_platform, source_import_id = excluded.source_import_id,
                        imported_at = excluded.imported_at, original_source_identifier = excluded.original_source_identifier
                    """.trimIndent(),
                    listOf(
                        sync.artist.id, sync.artist.name, sync.artist.imageUrl, sync.artist.genre,
                        sync.addedAt, sync.provenance?.sourcePlatform, sync.provenance?.sourceImportId,
                        sync.provenance?.importedAt, sync.provenance?.originalSourceIdentifier,
                    ),
                )
            }
        }
        Unit
    }

    override suspend fun applyRemoteHistory(sync: SyncedHistory) = withDb {
        db.transaction {
            if (sync.deletedAt != null) {
                db.run("DELETE FROM history WHERE sync_id = ?", listOf(sync.syncId))
            } else {
                upsertTrack(sync.track.copy(localPath = null, streamUrl = null))
                db.run(
                    """
                    INSERT INTO history(
                        track_id, played_at, played_ms, completed, skipped, sync_id,
                        source_platform, source_import_id, imported_at, source_event_id, source_uri
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(sync_id) DO UPDATE SET track_id = excluded.track_id, played_at = excluded.played_at,
                        played_ms = excluded.played_ms, completed = excluded.completed, skipped = excluded.skipped,
                        source_platform = excluded.source_platform, source_import_id = excluded.source_import_id,
                        imported_at = excluded.imported_at, source_event_id = excluded.source_event_id,
                        source_uri = excluded.source_uri
                    """.trimIndent(),
                    listOf(
                        sync.track.id, sync.playedAt, sync.playedMs, sync.completed, sync.skipped, sync.syncId,
                        sync.provenance?.sourcePlatform, sync.provenance?.sourceImportId,
                        sync.provenance?.importedAt, sync.provenance?.sourceEventId,
                        sync.provenance?.originalSourceIdentifier,
                    ),
                )
            }
            db.run(
                """
                DELETE FROM history WHERE source_import_id IS NULL AND id NOT IN
                    (SELECT id FROM history WHERE source_import_id IS NULL ORDER BY played_at DESC LIMIT 5000)
                """.trimIndent(),
            )
        }
        Unit
    }

    override suspend fun applyRemoteSearch(sync: SyncedSearch) = withDb {
        db.transaction {
            if (sync.deletedAt != null) {
                db.run(
                    "DELETE FROM search_history WHERE query_key = ? OR id = ?",
                    listOf(sync.queryKey, sync.id),
                )
            } else {
                val existing = db.query("SELECT id FROM search_history WHERE query_key = ?", listOf(sync.queryKey)) {
                    it.text("id")
                }.firstOrNull()
                if (existing != null) {
                    db.run(
                        """
                        UPDATE search_history SET query = ?, searched_at = ?, updated_at = ?,
                            source_platform = ?, source_import_id = ?, source_event_id = ?, imported_at = ?
                        WHERE id = ?
                        """.trimIndent(),
                        listOf(
                            sync.query, sync.searchedAt, currentTimeMillis(), sync.provenance?.sourcePlatform,
                            sync.provenance?.sourceImportId, sync.provenance?.sourceEventId,
                            sync.provenance?.importedAt, existing,
                        ),
                    )
                } else {
                    db.run(
                        """
                        INSERT INTO search_history(
                            id, query_key, query, searched_at, updated_at,
                            source_platform, source_import_id, source_event_id, imported_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent(),
                        listOf(
                            sync.id, sync.queryKey, sync.query, sync.searchedAt, currentTimeMillis(),
                            sync.provenance?.sourcePlatform, sync.provenance?.sourceImportId,
                            sync.provenance?.sourceEventId, sync.provenance?.importedAt,
                        ),
                    )
                }
            }
        }
        Unit
    }

    override suspend fun applyRemoteAlbum(sync: SyncedAlbum) = withDb {
        db.transaction {
            if (sync.deletedAt != null) {
                db.run("DELETE FROM liked_albums WHERE id = ?", listOf(sync.album.id))
            } else {
                db.run(
                    """
                    INSERT INTO liked_albums(
                        id, title, artist, artwork_url, year, track_count, genre, artist_id, added_at,
                        source_platform, source_import_id, imported_at, original_source_identifier
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(id) DO UPDATE SET title = excluded.title, artist = excluded.artist,
                        artwork_url = COALESCE(excluded.artwork_url, liked_albums.artwork_url),
                        year = excluded.year, track_count = excluded.track_count, genre = excluded.genre,
                        artist_id = excluded.artist_id, added_at = MIN(liked_albums.added_at, excluded.added_at),
                        source_platform = excluded.source_platform, source_import_id = excluded.source_import_id,
                        imported_at = excluded.imported_at, original_source_identifier = excluded.original_source_identifier
                    """.trimIndent(),
                    listOf(
                        sync.album.id, sync.album.title, sync.album.artist, sync.album.artworkUrl,
                        sync.album.year, sync.album.trackCount, sync.album.genre, sync.album.artistId,
                        sync.addedAt, sync.provenance?.sourcePlatform, sync.provenance?.sourceImportId,
                        sync.provenance?.importedAt, sync.provenance?.originalSourceIdentifier,
                    ),
                )
            }
        }
        Unit
    }

    override suspend fun applyRemoteImportBatch(sync: SyncedImportBatch) = withDb {
        db.run(
            """
            INSERT INTO import_batches(
                id, source_platform, fingerprint, imported_at, summary,
                playlists_count, tracks_count, likes_count, albums_count,
                artists_count, history_count, searches_count, deleted_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET source_platform = excluded.source_platform,
                fingerprint = excluded.fingerprint, imported_at = excluded.imported_at,
                summary = excluded.summary, playlists_count = excluded.playlists_count,
                tracks_count = excluded.tracks_count, likes_count = excluded.likes_count,
                albums_count = excluded.albums_count, artists_count = excluded.artists_count,
                history_count = excluded.history_count, searches_count = excluded.searches_count,
                deleted_at = excluded.deleted_at
            """.trimIndent(),
            listOf(
                sync.id, sync.sourcePlatform, sync.fingerprint, sync.importedAt, sync.summary,
                sync.playlists, sync.tracks, sync.likes, sync.albums, sync.artists,
                sync.history, sync.searches, sync.deletedAt,
            ),
        )
        Unit
    }

    override suspend fun clearSyncQueue() = withDb {
        db.transaction {
            db.run("DELETE FROM sync_outbox")
            db.run("DELETE FROM sync_tombstones")
        }
        Unit
    }

    override suspend fun applyRemotePreferences(preferences: SyncedPreferences) = withDb {
        db.transaction {
            fun put(key: String, value: String) {
                db.run(
                    "INSERT INTO settings(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                    listOf(key, value),
                )
            }
            put("market", preferences.market)
            put("autoplayEnabled", preferences.autoplayEnabled.toString())
            put("syncSearchHistory", preferences.syncSearchHistory.toString())
            put("pinnedPlaylistIds", preferences.pinnedPlaylistIds.joinToString("\n"))
        }
        Unit
    }

    override suspend fun syncCursor(key: String): String? = withDb {
        db.query("SELECT value FROM sync_cursors WHERE key = ?", listOf(key)) { it.text("value") }.firstOrNull()
    }

    override suspend fun setSyncCursor(key: String, value: String) = withDb {
        db.run(
            "INSERT INTO sync_cursors(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            listOf(key, value),
        )
        Unit
    }

    override suspend fun markSyncComplete(atMillis: Long, pullStartedAt: Long) = withDb {
        putSyncValue("last_synced_at", atMillis.toString())
        putSyncValue("last_pull_at", pullStartedAt.toString())
        Unit
    }

    override suspend fun lastSyncedAt(): Long? = withDb { syncValue("last_synced_at")?.toLongOrNull() }

    override suspend fun lastPullAt(): Long? = withDb { syncValue("last_pull_at")?.toLongOrNull() }

    override suspend fun upsertCloudTracks(tracks: List<Track>) = withDb {
        db.transaction { tracks.forEach { upsertTrack(it.copy(localPath = null, streamUrl = null)) } }
        Unit
    }

    override suspend fun cloudTracks(ids: List<String>): Map<String, Track> = withDb {
        if (ids.isEmpty()) return@withDb emptyMap()
        val result = mutableMapOf<String, Track>()
        ids.distinct().chunked(300).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            db.query("SELECT * FROM tracks WHERE id IN ($placeholders)", chunk) {
                val track = it.toTrack()
                result[track.id] = track
            }
        }
        result
    }

    private fun syncValue(key: String): String? =
        db.query("SELECT value FROM sync_state WHERE key = ?", listOf(key)) { it.text("value") }.firstOrNull()

    private fun putSyncValue(key: String, value: String) {
        db.run(
            "INSERT INTO sync_state(key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            listOf(key, value),
        )
    }

    private fun settingValue(key: String): String? =
        db.query("SELECT value FROM settings WHERE key = ?", listOf(key)) { it.text("value") }.firstOrNull()

    private fun enqueueUpsert(entityType: SyncEntityType, entityId: String, changedAt: Long = currentTimeMillis()) {
        val accountId = syncValue("account_id")
        db.run(
            """
            INSERT INTO sync_outbox(entity_type, entity_id, operation, changed_at, account_id) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(entity_type, entity_id) DO UPDATE SET
                operation = excluded.operation, changed_at = excluded.changed_at,
                account_id = COALESCE(excluded.account_id, sync_outbox.account_id)
            """.trimIndent(),
            listOf(entityType.wire, entityId, SyncOperation.UPSERT.wire, changedAt, accountId),
        )
        db.run(
            "DELETE FROM sync_tombstones WHERE entity_type = ? AND entity_id = ?",
            listOf(entityType.wire, entityId),
        )
    }

    private fun enqueueDelete(entityType: SyncEntityType, entityId: String) {
        val accountId = syncValue("account_id")
        db.run("DELETE FROM sync_outbox WHERE entity_type = ? AND entity_id = ?", listOf(entityType.wire, entityId))
        db.run(
            """
            INSERT INTO sync_tombstones(entity_type, entity_id, changed_at, account_id) VALUES (?, ?, ?, ?)
            ON CONFLICT(entity_type, entity_id) DO UPDATE SET
                changed_at = excluded.changed_at, account_id = COALESCE(excluded.account_id, sync_tombstones.account_id)
            """.trimIndent(),
            listOf(entityType.wire, entityId, currentTimeMillis(), accountId),
        )
    }

    private fun playlistProvenance(playlistId: String): ImportProvenance? =
        db.query(
            "SELECT source_platform, source_import_id, imported_at, original_source_identifier FROM playlists WHERE id = ?",
            listOf(playlistId),
        ) { it.provenance() }.firstOrNull()

    private fun applyProvenanceToPlaylist(playlistId: String, provenance: ImportProvenance?) {
        if (provenance == null) return
        db.run(
            "UPDATE playlists SET source_platform = ?, source_import_id = ?, imported_at = ?, original_source_identifier = ? WHERE id = ?",
            listOf(
                provenance.sourcePlatform, provenance.sourceImportId, provenance.importedAt,
                provenance.originalSourceIdentifier, playlistId,
            ),
        )
    }

    // ------------------------------------------------------------------ helpers

    private fun upsertTrack(track: Track) {
        db.run(
            """
            INSERT INTO tracks (id, title, artist, album, duration_ms, artwork_url, stream_url, source, artist_id, album_id, year, track_number, genre, explicit, local_path)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                title = excluded.title, artist = excluded.artist, album = excluded.album,
                duration_ms = excluded.duration_ms,
                artwork_url = COALESCE(excluded.artwork_url, tracks.artwork_url),
                stream_url = COALESCE(excluded.stream_url, tracks.stream_url),
                source = excluded.source,
                artist_id = COALESCE(excluded.artist_id, tracks.artist_id),
                album_id = COALESCE(excluded.album_id, tracks.album_id),
                year = COALESCE(excluded.year, tracks.year),
                track_number = COALESCE(excluded.track_number, tracks.track_number),
                genre = COALESCE(excluded.genre, tracks.genre),
                explicit = excluded.explicit,
                local_path = COALESCE(excluded.local_path, tracks.local_path)
            """.trimIndent(),
            listOf(
                track.id, track.title, track.artist, track.album, track.durationMs,
                track.artworkUrl, track.streamUrl, track.source.name, track.artistId,
                track.albumId, track.year, track.trackNumber, track.genre, track.explicit,
                track.localPath,
            ),
        )
    }

    private fun IosSqlite.Row.toTrack(): Track = Track(
        id = text("id").orEmpty(),
        title = text("title").orEmpty(),
        artist = text("artist").orEmpty(),
        album = text("album").orEmpty(),
        durationMs = long("duration_ms"),
        artworkUrl = text("artwork_url"),
        streamUrl = text("stream_url"),
        source = MusicSourceId.entries.firstOrNull { it.name == text("source") } ?: MusicSourceId.ARCHIVED,
        artistId = text("artist_id"),
        albumId = text("album_id"),
        year = intOrNull("year"),
        trackNumber = intOrNull("track_number"),
        genre = text("genre"),
        explicit = int("explicit") == 1,
        localPath = text("local_path"),
    )

    private fun IosSqlite.Row.toAlbum(): Album = Album(
        id = text("id").orEmpty(),
        title = text("title").orEmpty(),
        artist = text("artist").orEmpty(),
        artworkUrl = text("artwork_url"),
        year = intOrNull("year"),
        trackCount = int("track_count"),
        genre = text("genre"),
        artistId = text("artist_id"),
    )

    private fun IosSqlite.Row.toArtist(): Artist = Artist(
        id = text("id").orEmpty(),
        name = text("name").orEmpty(),
        imageUrl = text("image_url"),
        genre = text("genre"),
    )

    private fun IosSqlite.Row.toPlaylist(): Playlist = Playlist(
        id = text("id").orEmpty(),
        name = text("name").orEmpty(),
        description = text("description").orEmpty(),
        trackCount = int("track_count"),
        createdAt = long("created_at"),
        artworkUrl = text("artwork_url"),
        coverUrl = text("cover_url"),
        sourcePlatform = text("source_platform"),
    )

    private fun IosSqlite.Row.toEntry(): PlaylistTrackEntry = PlaylistTrackEntry(
        track = toTrack(),
        addedAt = long("added_at"),
        entryId = text("entry_id").orEmpty(),
        position = int("position"),
        sourcePlatform = text("source_platform"),
        sourceImportId = text("source_import_id"),
        importedAt = longOrNull("imported_at"),
    )

    private fun IosSqlite.Row.provenance(): ImportProvenance? {
        val platform = text("source_platform") ?: return null
        return ImportProvenance(
            sourcePlatform = platform,
            sourceImportId = text("source_import_id").orEmpty(),
            importedAt = longOrNull("imported_at") ?: 0,
            sourceEventId = text("source_event_id"),
            originalSourceIdentifier = text("original_source_identifier"),
        )
    }

    private companion object {
        const val PREFERENCES_ID = "preferences"
        val SYNCED_SETTINGS = setOf("market", "autoplayEnabled", "syncSearchHistory", "pinnedPlaylistIds")
    }
}

private fun newUuid(): String = NSUUID().UUIDString.lowercase()

/**
 * Deterministic UUID-shaped id for imported rows. Desktop uses
 * UUID.nameUUIDFromBytes (MD5); iOS cannot call that JVM API, so this builds a
 * stable 128-bit digest with the same input and formats it as a valid UUID.
 */
private fun stableUuid(value: String): String {
    val bytes = value.encodeToByteArray()
    val parts = LongArray(4) { seed ->
        var hash = -0x340d631b7bdddcdbL xor (seed.toLong() * 0x9e3779b97f4a7c15UL.toLong())
        bytes.forEach { byte ->
            hash = (hash xor (byte.toLong() and 0xff)) * 0x100000001b3L
        }
        hash
    }
    val hex = parts.joinToString("") { it.toULong().toString(16).padStart(16, '0') }.take(32).toCharArray()
    hex[12] = '3'
    hex[16] = '8'
    val text = hex.concatToString()
    return "${text.substring(0, 8)}-${text.substring(8, 12)}-${text.substring(12, 16)}-${text.substring(16, 20)}-${text.substring(20, 32)}"
}
