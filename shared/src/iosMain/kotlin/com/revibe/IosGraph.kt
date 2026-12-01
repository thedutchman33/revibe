@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe

import com.revibe.account.AuthApi
import com.revibe.account.AuthManager
import com.revibe.account.CloudConfig
import com.revibe.account.IosKeychainAuthSessionStore
import com.revibe.account.IosOAuthLauncher
import com.revibe.catalog.CatalogRepository
import com.revibe.catalog.MusicSourceManager
import com.revibe.catalog.WikipediaArtistKnowledge
import com.revibe.data.IosLibraryStore
import com.revibe.image.IosArtworkLoader
import com.revibe.imports.ImportRepository
import com.revibe.library.LibraryRepository
import com.revibe.local.IosLocalLibrary
import com.revibe.lyrics.LrcRedLyricsSource
import com.revibe.lyrics.LrclibLyricsSource
import com.revibe.lyrics.LyricsProviderResolver
import com.revibe.lyrics.LyricsRepository
import com.revibe.lyrics.UnisonLyricsSource
import com.revibe.platform.IosDataReset
import com.revibe.platform.IosFolderPicker
import com.revibe.playback.DefaultTrackStreamResolver
import com.revibe.playback.IosPlaybackEngine
import com.revibe.playback.PlaybackSessionRepository
import com.revibe.playback.PlayerController
import com.revibe.provider.ArtworkResolver
import com.revibe.provider.DeezerArtworkProvider
import com.revibe.provider.MusicBrainzArtworkProvider
import com.revibe.recommendation.AutoplayService
import com.revibe.recommendation.InnerTubeNativeQueueProvider
import com.revibe.settings.SettingsRepository
import com.revibe.spotify.SpotifyClient
import com.revibe.spotify.SpotifyConfig
import com.revibe.spotify.SpotifyImportManager
import com.revibe.spotify.SpotifyLinkImporter
import com.revibe.sync.CloudSyncApi
import com.revibe.sync.SyncEngine
import com.revibe.update.createIosUpdateService
import com.revibe.youtube.YouTubeMusicSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSTemporaryDirectory
import platform.UIKit.UIDevice

/** Builds the single iOS dependency graph from the same repositories as desktop. */
fun createIosGraph(): AppGraph {
    val homeDir = applicationSupportDirectory()
    val io = Dispatchers.Default
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http = HttpClient(Darwin) {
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
            header("User-Agent", "Revibe/${RevibeBuildInfo.version} (iOS; https://github.com/revibe)")
            header("Accept-Language", "en")
        }
    }

    val youtubeHttp = HttpClient(Darwin) {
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

    val store = IosLibraryStore("$homeDir/revibe.db")
    val settings = SettingsRepository(store)

    val library = LibraryRepository(store)
    val playbackSession = PlaybackSessionRepository(store)
    // AVPlayer cannot decode WebM/Opus, so the iOS resolver asks for AAC/MP4.
    val youtube = YouTubeMusicSource(youtubeHttp, preferAac = true)
    val streamResolver = DefaultTrackStreamResolver(youtube)
    val catalog = CatalogRepository(
        sources = MusicSourceManager(listOf(youtube)),
        knowledge = WikipediaArtistKnowledge(http),
    )
    val imports = ImportRepository(catalog = catalog, library = library, store = store)
    val spotify = SpotifyImportManager(
        clientFactory = { SpotifyClient.create(SpotifyConfig(engineFactory = Darwin)) },
        loadStoredSession = { store.getSetting("spotifySession") },
        saveStoredSession = { store.setSetting("spotifySession", it) },
    )
    val spotifyLink = SpotifyLinkImporter(http)
    val autoplay = AutoplayService(
        provider = InnerTubeNativeQueueProvider(
            youtube = youtube,
            catalog = catalog,
            market = { settings.settings.value.market },
        ),
    )

    val engine = IosPlaybackEngine()
    val player = PlayerController(
        engine = engine,
        library = library,
        scope = appScope,
        initialVolume = settings.settings.value.volume,
        resolver = streamResolver,
        autoplay = autoplay,
        initialAutoplayEnabled = settings.settings.value.autoplayEnabled,
    )
    engine.trackProvider = { player.state.value.current }

    val lyrics = LyricsRepository(
        http,
        store,
        LyricsProviderResolver(
            LrclibLyricsSource(http),
            LrcRedLyricsSource(http),
            UnisonLyricsSource(http),
        ),
    )
    val artwork = IosArtworkLoader(http)
    val artworkResolver = ArtworkResolver(
        listOf(
            MusicBrainzArtworkProvider(http),
            DeezerArtworkProvider(http),
        ),
    )
    val local = IosLocalLibrary(store)

    val device = UIDevice.currentDevice
    val platformName = "iOS ${device.systemVersion} · ${device.model}"
    val cloudConfig = CloudConfig(
        url = RevibeBuildInfo.supabaseUrl,
        anonKey = RevibeBuildInfo.supabaseAnonKey,
    )
    val auth = AuthManager(
        config = cloudConfig,
        api = AuthApi(http, cloudConfig, clientInfo = "revibe-ios"),
        sessionStore = IosKeychainAuthSessionStore(),
        oauth = IosOAuthLauncher(cloudConfig),
        recoveryRedirectUri = null,
    )
    val sync = SyncEngine(
        api = CloudSyncApi(http, cloudConfig, clientInfo = "revibe-ios"),
        auth = auth,
        store = store,
        settings = settings,
        deviceName = "${device.model} · iOS",
        platform = platformName,
        scope = appScope,
    )

    return AppGraph(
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
        updates = createIosUpdateService(RevibeBuildInfo.version, appScope),
        local = local,
        folderPicker = IosFolderPicker(),
        imports = imports,
        spotify = spotify,
        spotifyLink = spotifyLink,
        spotifyBrowserLogin = null,
        io = io,
        appScope = appScope,
        platformName = platformName,
        dataDirectory = homeDir,
        dataReset = IosDataReset(homeDir, store),
        appVersion = RevibeBuildInfo.version,
    )
}

private fun applicationSupportDirectory(): String {
    val base = NSSearchPathForDirectoriesInDomains(
        NSApplicationSupportDirectory,
        NSUserDomainMask,
        true,
    ).firstOrNull() as? String ?: NSTemporaryDirectory()
    val directory = "$base/Revibe"
    NSFileManager.defaultManager.createDirectoryAtPath(directory, true, null, null)
    return directory
}
