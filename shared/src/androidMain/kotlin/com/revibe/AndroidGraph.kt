package com.revibe

import android.content.Context
import android.os.Build
import com.revibe.account.AuthApi
import com.revibe.account.AuthManager
import com.revibe.account.AndroidAuthSessionStore
import com.revibe.account.AndroidOAuthLauncher
import com.revibe.account.AndroidPasswordRecoveryStore
import com.revibe.account.CloudConfig
import com.revibe.account.CloudEnvironment
import com.revibe.catalog.CatalogRepository
import com.revibe.catalog.MusicSourceManager
import com.revibe.catalog.WikipediaArtistKnowledge
import com.revibe.data.AndroidLibraryStore
import com.revibe.image.AndroidArtworkLoader
import com.revibe.image.RetainedArtworkStore
import com.revibe.image.createRevibeImageLoader
import com.revibe.imports.ImportRepository
import com.revibe.library.LibraryRepository
import com.revibe.local.AndroidLocalLibrary
import com.revibe.lyrics.LrcRedLyricsSource
import com.revibe.lyrics.LrclibLyricsSource
import com.revibe.lyrics.LyricsProviderResolver
import com.revibe.lyrics.LyricsRepository
import com.revibe.lyrics.UnisonLyricsSource
import com.revibe.playback.AndroidPlaybackEngine
import com.revibe.playback.DefaultTrackStreamResolver
import com.revibe.playback.PlaybackSessionRepository
import com.revibe.playback.PlayerController
import com.revibe.platform.AndroidFolderPicker
import com.revibe.platform.AndroidImportFilePicker
import com.revibe.provider.ArtworkResolver
import com.revibe.provider.DeezerArtworkProvider
import com.revibe.provider.MusicBrainzArtworkProvider
import com.revibe.recommendation.AutoplayService
import com.revibe.recommendation.InnerTubeNativeQueueProvider
import com.revibe.settings.SettingsRepository
import com.revibe.sync.CloudSyncApi
import com.revibe.sync.SyncEngine
import com.revibe.update.AndroidPublisherVerifier
import com.revibe.update.AndroidUpdateDownloader
import com.revibe.update.AndroidUpdateHasher
import com.revibe.update.AndroidUpdateInstaller
import com.revibe.update.AndroidUpdateManifestClient
import com.revibe.update.AndroidUpdateStateStore
import com.revibe.update.UpdateConfig
import com.revibe.update.UpdateService
import com.revibe.youtube.YouTubeMusicSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json

/** The single process-wide graph plus the player engine the service exposes. */
class AndroidRevibe(
    val graph: AppGraph,
    val engine: AndroidPlaybackEngine,
    val store: AndroidLibraryStore,
    val imageLoader: coil3.ImageLoader,
)

/**
 * Builds the Android dependency graph from the same shared repositories the
 * desktop app uses. Only storage, HTTP engine, audio output, OAuth and file
 * pickers differ.
 */
fun createAndroidRevibe(context: Context, appVersion: String): AndroidRevibe {
    val io = Dispatchers.IO
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http = HttpClient(OkHttp) {
        expectSuccess = false
        followRedirects = true
        install(ContentNegotiation) {
            json(
                Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                    explicitNulls = false
                    coerceInputValues = true
                },
            )
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 25_000
            connectTimeoutMillis = 12_000
            socketTimeoutMillis = 25_000
        }
        defaultRequest {
            header("User-Agent", "Revibe/$appVersion (Android; https://github.com/revibe)")
            header("Accept-Language", "en")
        }
    }

    // InnerTubeX manages YouTube's own headers and visitor data.
    val youtubeHttp = HttpClient(OkHttp) {
        expectSuccess = false
        followRedirects = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 45_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 45_000
        }
    }

    val store = AndroidLibraryStore(context, io)
    val settings = SettingsRepository(store)
    // Settings load from AppViewModel's startup coroutine. Blocking Application
    // creation on SQLite was delaying the first frame on cold start.

    val library = LibraryRepository(store)
    val playbackSession = PlaybackSessionRepository(store)
    val youtube = YouTubeMusicSource(youtubeHttp)
    val streamResolver = DefaultTrackStreamResolver(youtube)
    val catalog = CatalogRepository(
        sources = MusicSourceManager(listOf(youtube)),
        knowledge = WikipediaArtistKnowledge(http),
    )
    val imports = ImportRepository(catalog = catalog, library = library, store = store)
    val autoplay = AutoplayService(
        provider = InnerTubeNativeQueueProvider(
            youtube = youtube,
            catalog = catalog,
            market = { settings.settings.value.market },
        ),
    )

    val engine = AndroidPlaybackEngine(context)
    val player = PlayerController(
        engine = engine,
        library = library,
        scope = appScope,
        initialVolume = settings.settings.value.volume,
        resolver = streamResolver,
        autoplay = autoplay,
        initialAutoplayEnabled = settings.settings.value.autoplayEnabled,
    )
    // The controller updates `current` before it calls engine.load, so the engine
    // can attach metadata to the MediaItem without another hook in shared code.
    engine.trackProvider = { player.state.value.current }

    val retainedArtwork = RetainedArtworkStore(context, appScope)
    val imageLoader = createRevibeImageLoader(context, appVersion, retainedArtwork)
    val lyrics = LyricsRepository(
        http,
        store,
        LyricsProviderResolver(
            LrclibLyricsSource(http),
            LrcRedLyricsSource(http),
            UnisonLyricsSource(http),
        ),
    )
    val artwork = AndroidArtworkLoader(context, imageLoader, retainedArtwork)
    val artworkResolver = ArtworkResolver(
        listOf(
            MusicBrainzArtworkProvider(http),
            DeezerArtworkProvider(http),
        ),
    )
    val local = AndroidLocalLibrary(context, store, io)

    val platformName = "Android ${Build.VERSION.RELEASE} · ${Build.MODEL}"

    val cloudConfig = CloudConfig(
        url = System.getenv(CloudEnvironment.URL_KEY)?.takeIf { it.isNotBlank() }
            ?: RevibeBuildInfo.supabaseUrl,
        anonKey = System.getenv(CloudEnvironment.ANON_KEY)?.takeIf { it.isNotBlank() }
            ?: RevibeBuildInfo.supabaseAnonKey,
    )
    val auth = AuthManager(
        config = cloudConfig,
        api = AuthApi(http, cloudConfig, clientInfo = "revibe-android"),
        sessionStore = AndroidAuthSessionStore(context),
        oauth = AndroidOAuthLauncher(context, cloudConfig),
        recoveryStore = AndroidPasswordRecoveryStore(context),
        // The deep-link Activity routes this flow to completePasswordReset().
        recoveryRedirectUri = "${AndroidOAuthLauncher.DEFAULT_REDIRECT}?flow=recovery",
    )
    val sync = SyncEngine(
        api = CloudSyncApi(http, cloudConfig, clientInfo = "revibe-android"),
        auth = auth,
        store = store,
        settings = settings,
        deviceName = "${Build.MANUFACTURER} ${Build.MODEL} · Android",
        platform = platformName,
        scope = appScope,
    )

    // Same release channel as desktop; the manifest client picks the APK asset.
    val updates = UpdateService(
        config = UpdateConfig(
            currentVersion = RevibeBuildInfo.version,
            manifestUrl = "https://api.github.com/repos/thedutchman33/revibe/releases/latest",
            publisher = "",
            updatesDirectory = java.io.File(context.cacheDir, "updates").apply { mkdirs() }.absolutePath,
            allowUnsignedInstaller = true,
            installerExtensions = listOf("apk"),
        ),
        manifestClient = AndroidUpdateManifestClient(RevibeBuildInfo.version),
        downloader = AndroidUpdateDownloader(),
        hasher = AndroidUpdateHasher,
        publisherVerifier = AndroidPublisherVerifier,
        installer = AndroidUpdateInstaller(context),
        stateStore = AndroidUpdateStateStore(context),
        scope = appScope,
    )

    val graph = AppGraph(
        catalog = catalog,
        library = library,
        player = player,
        playbackSession = playbackSession,
        youtube = youtube,
        streamResolver = streamResolver,
        lyrics = lyrics,
        artwork = artwork,
        artworkResolver = artworkResolver,
        settings = settings,
        auth = auth,
        sync = sync,
        updates = updates,
        local = local,
        folderPicker = AndroidFolderPicker(),
        importFilePicker = AndroidImportFilePicker(),
        imports = imports,
        io = io,
        appScope = appScope,
        platformName = platformName,
        dataDirectory = context.filesDir.absolutePath,
        dataReset = AndroidDataReset(context, store),
        appVersion = appVersion,
    )
    return AndroidRevibe(graph, engine, store, imageLoader)
}
