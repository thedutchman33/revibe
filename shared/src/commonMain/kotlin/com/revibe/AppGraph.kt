package com.revibe

import com.revibe.account.AuthManager
import com.revibe.analytics.Analytics
import com.revibe.analytics.NoOpAnalytics
import com.revibe.catalog.CatalogRepository
import com.revibe.developers.DeveloperChoiceRepository
import com.revibe.image.ArtworkLoader
import com.revibe.imports.ImportRepository
import com.revibe.library.LibraryRepository
import com.revibe.local.LocalLibrary
import com.revibe.lyrics.LyricsRepository
import com.revibe.personalization.MadeForYouService
import com.revibe.playback.PlaybackSessionRepository
import com.revibe.playback.PlayerController
import com.revibe.playback.TrackStreamResolver
import com.revibe.provider.ArtworkResolver
import com.revibe.settings.SettingsRepository
import com.revibe.spotify.SpotifyBrowserLogin
import com.revibe.spotify.SpotifyImportManager
import com.revibe.spotify.SpotifyLinkImporter
import com.revibe.sync.SyncEngine
import com.revibe.update.UpdateService
import com.revibe.youtube.YouTubeMusicSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** Platform file picker used for local library folders. */
interface FolderPicker {
    suspend fun pickFolder(): String?
}

/**
 * Deletes this installation's local data while leaving every cloud account and
 * other device untouched. Implementations only remove their own platform's
 * stores and never call a Supabase endpoint.
 */
interface AppDataReset {
    /** Removes the local database, saved session, preferences and caches. */
    suspend fun clearLocalData()

    /** Starts a fresh process so closed databases and in-memory caches are gone. */
    fun relaunch(): Boolean
}

/**
 * Explicit dependency graph. Small enough that a DI framework would add noise;
 * when Android/iOS targets land this is the one place that grows.
 */
class AppGraph(
    val catalog: CatalogRepository,
    val library: LibraryRepository,
    val player: PlayerController,
    val playbackSession: PlaybackSessionRepository,
    val youtube: YouTubeMusicSource,
    val streamResolver: TrackStreamResolver,
    val lyrics: LyricsRepository,
    val artwork: ArtworkLoader,
    val artworkResolver: ArtworkResolver,
    val settings: SettingsRepository,
    val auth: AuthManager,
    val sync: SyncEngine,
    val developerChoice: DeveloperChoiceRepository,
    val updates: UpdateService,
    val local: LocalLibrary,
    val folderPicker: FolderPicker,
    val imports: ImportRepository,
    val spotify: SpotifyImportManager,
    val spotifyLink: SpotifyLinkImporter,
    val spotifyBrowserLogin: SpotifyBrowserLogin?,
    val io: CoroutineDispatcher,
    val appScope: CoroutineScope,
    val platformName: String,
    val dataDirectory: String,
    val dataReset: AppDataReset,
    val appVersion: String,
    /** Firebase on Android; [NoOpAnalytics] on desktop and in tests. */
    val analytics: Analytics = NoOpAnalytics,
) {
    /** One cache-coordinated Made for You pipeline per app graph. */
    val recommendations: MadeForYouService by lazy { MadeForYouService(catalog, library) }
}
