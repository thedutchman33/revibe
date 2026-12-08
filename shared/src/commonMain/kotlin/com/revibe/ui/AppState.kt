package com.revibe.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.revibe.AppGraph
import com.revibe.account.AccountState
import com.revibe.analytics.AnalyticsSources
import com.revibe.analytics.trackPlaylistCreated
import com.revibe.analytics.trackSearchPerformed
import com.revibe.analytics.trackTrackAddedToPlaylist
import com.revibe.analytics.trackTrackLiked
import com.revibe.imports.ImportHistoryItem
import com.revibe.imports.ImportProgress
import com.revibe.imports.MatchStatus
import com.revibe.imports.ImportSummary
import com.revibe.imports.SpotifyPlaylistPreview
import com.revibe.account.AuthException
import com.revibe.account.AuthValidation
import com.revibe.catalog.ArtistKnowledge
import com.revibe.account.StoredSession
import com.revibe.developers.DeveloperChoiceException
import com.revibe.developers.AdminNotificationDestination
import com.revibe.developers.AndroidDevice
import com.revibe.developers.DeveloperChoicePlaylist
import com.revibe.developers.PushNotificationRecord
import com.revibe.developers.PushRecipient
import com.revibe.model.Album
import com.revibe.model.AlbumDetail
import com.revibe.model.LayoutSpec
import com.revibe.model.Artist
import com.revibe.model.ArtistDetail
import com.revibe.model.PlayedPlaylist
import com.revibe.model.PlayedTrack
import com.revibe.model.Playlist
import com.revibe.model.PlaylistTrackEntry
import com.revibe.model.ScanReport
import com.revibe.model.SearchKind
import com.revibe.model.SearchResults
import com.revibe.model.Track
import com.revibe.model.UserActivitySnapshot
import com.revibe.image.artworkColorSourceUrl
import com.revibe.lyrics.Lyrics
import com.revibe.personalization.HomepagePlan
import com.revibe.personalization.HomepageSectionKind
import com.revibe.personalization.HomepageSectionManager
import com.revibe.personalization.UserMaturity
import com.revibe.platform.isoToMillis
import com.revibe.playback.PlaybackSession
import com.revibe.spotify.SpotifyLinkInfo
import com.revibe.spotify.SpotifyPlaylistMeta
import com.revibe.ui.theme.RevibeColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

sealed interface Route {
    data object Home : Route
    data object Search : Route
    data object Library : Route
    data object Liked : Route
    data object Local : Route
    data object Settings : Route
    data object Account : Route
    data object SpotifyAccount : Route
    data object Admin : Route
    data class DeveloperChoiceRoute(val id: String) : Route
    data class AlbumRoute(val id: String) : Route
    data class ArtistRoute(val id: String) : Route
    data class PlaylistRoute(val id: String) : Route
}

/** Stable screen labels for analytics; route ids and content stay off the wire. */
private fun Route.screenName(): String = when (this) {
    Route.Home -> "home"
    Route.Search -> "search"
    Route.Library -> "library"
    Route.Liked -> "liked_songs"
    Route.Local -> "local_files"
    Route.Settings -> "settings"
    Route.Account -> "account"
    Route.SpotifyAccount -> "spotify_import"
    Route.Admin -> "admin"
    is Route.DeveloperChoiceRoute -> "developer_choice"
    is Route.AlbumRoute -> "album"
    is Route.ArtistRoute -> "artist"
    is Route.PlaylistRoute -> "playlist"
}

enum class RightTab(val label: String) { NOW_PLAYING("Now playing"), LYRICS("Lyrics"), QUEUE("Queue") }

/** The home filter chips. Each one maps to real catalog discovery queries. */
enum class HomeCategory(val label: String) {
    ALL("All"),
    BOLLYWOOD("Bollywood"),
    GLOBAL_POP("Global Pop"),
    INDIE("Indie"),
    NINETIES("90s Songs"),
    PUNJABI("Punjabi"),
    LOFI("Lo-fi"),
}

/** A single card in a shelf, independent of whether it is a track, album or artist. */
@Serializable
data class MediaItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String?,
    val round: Boolean = false,
    val track: Track? = null,
    val album: Album? = null,
    val artist: Artist? = null,
)

@Serializable
data class Shelf(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val items: List<MediaItem> = emptyList(),
)

@Serializable
private data class HomeShelfCache(
    val market: String,
    val discovery: List<Shelf> = emptyList(),
    val personal: List<Shelf> = emptyList(),
    val mixed: Shelf? = null,
    val india: Shelf? = null,
    val savedAt: Long = 0L,
)

private val homeCacheJson = Json { ignoreUnknownKeys = true; isLenient = true }
private const val HOME_CACHE_KEY = "home_shelves_v1"
private const val BOLLYWOOD_NOW_QUERY = "bollywood hits"

private data class HomeLocalData(
    val activity: UserActivitySnapshot,
    val recent: List<Track>,
    val history: List<PlayedTrack>,
    val followed: List<Artist>,
    val playlists: List<Playlist>,
    val recentPlaylists: List<PlayedPlaylist>,
) {
    val hasContent: Boolean
        get() = recent.isNotEmpty() || history.isNotEmpty() || followed.isNotEmpty() ||
            playlists.isNotEmpty() || recentPlaylists.isNotEmpty()
}

data class PlaylistDetail(
    val playlist: Playlist,
    val tracks: List<Track>,
    val entries: List<PlaylistTrackEntry> = emptyList(),
)

/**
 * Compose state holder. Intentionally explicit: every screen's data, loading and
 * error state is visible here rather than hidden in dozens of tiny view models.
 */
class AppViewModel(private val graph: AppGraph) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var route by mutableStateOf<Route>(Route.Home)
        private set
    var backStack by mutableStateOf<List<Route>>(emptyList())
        private set
    var forwardStack by mutableStateOf<List<Route>>(emptyList())
        private set

    var homeLoading by mutableStateOf(true)
        private set
    var homeError by mutableStateOf<String?>(null)
        private set
    var shelves by mutableStateOf<List<Shelf>>(emptyList())
        private set
    var recentTracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var followedArtistCards by mutableStateOf<List<Artist>>(emptyList())
        private set

    /** Real, local-only activity summary used by the homepage maturity system. */
    var activity by mutableStateOf(UserActivitySnapshot())
        private set
    var maturity by mutableStateOf(UserMaturity.NEW)
        private set
    var homePlan by mutableStateOf(HomepageSectionManager.plan(UserActivitySnapshot(), false))
        private set
    var personalShelves by mutableStateOf<List<Shelf>>(emptyList())
        private set
    var mixedForYou by mutableStateOf<Shelf?>(null)
        private set
    var indiaHits by mutableStateOf<Shelf?>(null)
        private set
    var recentHistory by mutableStateOf<List<PlayedTrack>>(emptyList())
        private set
    var homeCategory by mutableStateOf(HomeCategory.ALL)
        private set
    var categoryShelves by mutableStateOf<List<Shelf>>(emptyList())
        private set
    var categoryLoading by mutableStateOf(false)
        private set
    var categoryError by mutableStateOf<String?>(null)
        private set

    /** Playlists with a real persisted play, newest first. Drives the home grid. */
    var recentlyPlayedPlaylists by mutableStateOf<List<PlayedPlaylist>>(emptyList())

    /** Up to four distinct track artworks for every library playlist, used for mosaics. */
    var playlistCollageArtworks by mutableStateOf<Map<String, List<String>>>(emptyMap())
        private set

    /**
     * Catalog album covers for Home cards. The play history only knows the
     * played track's thumbnail, which is often a single or video cover; resolving
     * by album id keeps every album card in step with its detail page.
     */
    private val albumArtworkCache = mutableStateMapOf<String, String>()
    private val albumArtworkInFlight = mutableSetOf<String>()

    /** Library collection that started the current queue, used to highlight it in Your Library. */
    var playingPlaylistId by mutableStateOf<String?>(null)
        private set
    var playingAlbumId by mutableStateOf<String?>(null)
        private set

    var searchQuery by mutableStateOf("")
        private set
    var searchResults by mutableStateOf<SearchResults?>(null)
        private set
    var searchLoading by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    var searchTab by mutableStateOf(0)
        private set
    var searchMoreLoading by mutableStateOf(false)
        private set
    var recentSearches by mutableStateOf<List<String>>(emptyList())
        private set

    private val currentSearchKind: SearchKind?
        get() = when (searchTab) {
            0 -> SearchKind.SONGS
            1 -> SearchKind.ALBUMS
            2 -> SearchKind.ARTISTS
            3 -> SearchKind.PLAYLISTS
            else -> null
        }

    /** True while the active tab still has a provider continuation to load. */
    val searchHasMore: Boolean
        get() = currentSearchKind?.let { kind ->
            searchResults?.continuations?.tokenFor(kind) != null
        } == true

    var libraryTab by mutableStateOf(0)
        private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList())
        private set
    var likedTracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var likedAlbums by mutableStateOf<List<Album>>(emptyList())
        private set
    var followedArtists by mutableStateOf<List<Artist>>(emptyList())
        private set
    var likedIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var albumDetail by mutableStateOf<AlbumDetail?>(null)
        private set
    var artistDetail by mutableStateOf<ArtistDetail?>(null)
        private set
    var playlistDetail by mutableStateOf<PlaylistDetail?>(null)
        private set
    var importingPlaylist by mutableStateOf(false)
        private set
    var detailLoading by mutableStateOf(false)
        private set
    var detailError by mutableStateOf<String?>(null)
        private set

    var localTracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var scanFolders by mutableStateOf<List<String>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var scanProgress by mutableStateOf(0 to 0)
        private set
    var scanReport by mutableStateOf<ScanReport?>(null)
        private set

    var rightTab by mutableStateOf(RightTab.NOW_PLAYING)
    var rightPanelVisible by mutableStateOf(true)
        private set

    /** Non-null while the right rail is showing the playlist song picker. */
    var addToPlaylistPlaylistId by mutableStateOf<String?>(null)
        private set
    var addToPlaylistQuery by mutableStateOf("")
        private set
    var addToPlaylistResults by mutableStateOf<List<Track>>(emptyList())
        private set
    var addToPlaylistSuggestions by mutableStateOf<List<Track>>(emptyList())
        private set
    var addToPlaylistAddedIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var addToPlaylistLoading by mutableStateOf(false)
        private set
    var addToPlaylistError by mutableStateOf<String?>(null)
        private set
    var compactSidebar by mutableStateOf(false)
        private set

    /** Playlist ids pinned to the top of Your Library, persisted in settings. */
    var pinnedPlaylistIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var leftPanelWidth by mutableStateOf(LayoutSpec.LEFT_DEFAULT)
        private set
    var rightPanelWidth by mutableStateOf(LayoutSpec.RIGHT_DEFAULT)
        private set
    var market by mutableStateOf("IN")
        private set
    var accent by mutableStateOf(RevibeColors.Accent)
        private set

    /** Catalog artwork first, then a matched enrichment provider. */
    var currentArtworkUrl by mutableStateOf<String?>(null)

    /** Guards player surfaces against painting the previous track's resolved cover. */
    var currentArtworkTrackId by mutableStateOf<String?>(null)
        private set
    var lyrics by mutableStateOf<Lyrics?>(null)
        private set
    var lyricsLoading by mutableStateOf(false)
        private set
    var lyricsOffsetMs by mutableStateOf(0L)
        private set
    var artistKnowledge by mutableStateOf<ArtistKnowledge?>(null)
        private set
    var toast by mutableStateOf<String?>(null)
        private set
    var showCreatePlaylist by mutableStateOf(false)
    var showAuthModal by mutableStateOf(false)
    var authStartSignUp by mutableStateOf(false)
        private set
    var addToPlaylistTrack by mutableStateOf<Track?>(null)
    /** Playlist awaiting a delete confirmation from a library context menu. */
    var playlistPendingDelete by mutableStateOf<Playlist?>(null)
        private set
    var nowPlayingExpanded by mutableStateOf(false)
    var miniplayer by mutableStateOf(false)
        private set
    var showAboutDialog by mutableStateOf(false)

    /** True while the Spotify account import screen is loading or saving. */
    var spotifyDirectBusy by mutableStateOf(false)
        private set
    var spotifyDirectProgress by mutableStateOf(ImportProgress("Ready"))
        private set
    var spotifyDirectError by mutableStateOf<String?>(null)
        private set
    var spotifyAccountPlaylists by mutableStateOf<List<SpotifyPlaylistMeta>?>(null)
        private set
    var spotifySelectedUris by mutableStateOf<Set<String>>(emptySet())
        private set
    var spotifyPreviews by mutableStateOf<List<SpotifyPlaylistPreview>>(emptyList())
        private set
    var spotifyPreviewIndex by mutableStateOf(0)
        private set
    var spotifyPreviewDestination by mutableStateOf<String?>(null)
    var spotifyPreviewName by mutableStateOf("")
    var spotifyLinkInput by mutableStateOf("")
    private var spotifyLinkDraftJob: Job? = null
    private var spotifyLinkLookupJob: Job? = null

    /** Name and size of the pasted playlist, read before the import starts. */
    var spotifyLinkInfo by mutableStateOf<SpotifyLinkInfo?>(null)
        private set

    /** True when the field holds text that is not a Spotify playlist or album link. */
    val spotifyLinkInvalid: Boolean
        get() = spotifyLinkInput.isNotBlank() && !graph.spotifyLink.isPlaylistOrAlbumLink(spotifyLinkInput)
    var spotifyDirectSummary by mutableStateOf<ImportSummary?>(null)

    /** True when the screen was opened from "Import playlist", so the link form leads. */
    var spotifyLinkEntry by mutableStateOf(false)
        private set
    var spotifyDirectFailures by mutableStateOf<List<String>>(emptyList())
        private set

    /** Live authentication state for the Spotify web-player session. */
    val spotifyAuthState = graph.spotify.authenticated
    val spotifyBrowserLoginAvailable: Boolean
        get() = graph.spotifyBrowserLogin?.isAvailable == true

    var importHistory by mutableStateOf<List<ImportHistoryItem>>(emptyList())
        private set
    var importHistoryLoading by mutableStateOf(false)
        private set
    var undoImportBusy by mutableStateOf(false)
        private set

    val accountState = graph.auth.state
    val syncStatus = graph.sync.status

    /** Public Developer's Choice shelf. Backend-driven and readable by guests. */
    val developerChoice = graph.developerChoice.published
    var developerChoiceDetail by mutableStateOf<DeveloperChoicePlaylist?>(null)
        private set

    /** Administrator state. All writes are still authorized by the backend. */
    var adminPublications by mutableStateOf<List<DeveloperChoicePlaylist>>(emptyList())
        private set
    var adminRecipients by mutableStateOf<List<PushRecipient>>(emptyList())
        private set
    /** Every reporting Android install, including signed-out guests. */
    var adminAndroidDevices by mutableStateOf<List<AndroidDevice>>(emptyList())
        private set
    var adminNotificationHistory by mutableStateOf<List<PushNotificationRecord>>(emptyList())
        private set
    var adminBusy by mutableStateOf(false)
        private set
    var adminPublishBusy by mutableStateOf(false)
        private set
    var adminNotificationBusy by mutableStateOf(false)
        private set
    var adminHistoryClearBusy by mutableStateOf(false)
        private set
    var adminError by mutableStateOf<String?>(null)
        private set
    var adminNotice by mutableStateOf<String?>(null)
        private set
    var adminNotificationTitle by mutableStateOf("")
        private set
    var adminNotificationBody by mutableStateOf("")
        private set
    var adminNotificationRoute by mutableStateOf("")
        private set

    /** Pickable notification destinations; published Developer's Choice entries are listed by title. */
    val adminNotificationDestinations: List<AdminNotificationDestination>
        get() = buildList {
            add(AdminNotificationDestination("Home", ""))
            add(AdminNotificationDestination("Library", "library"))
            add(AdminNotificationDestination("Search", "search"))
            add(AdminNotificationDestination("Account", "account"))
            adminPublications
                .filter { it.published }
                .forEach { publication ->
                    add(
                        AdminNotificationDestination(
                            label = "Developer's Choice · ${publication.title}",
                            route = "developer_choice:${publication.id}",
                        ),
                    )
                }
        }

    var adminAudience by mutableStateOf("all")
        private set
    var adminSelectedRecipients by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Last FCM token delivered by the Android service; guests register too. */
    var fcmToken by mutableStateOf<String?>(null)
        private set

    val isAdmin: Boolean
        get() = (accountState.value as? AccountState.SignedIn)?.user?.isAdmin == true
    val updateState = graph.updates.state
    var authBusy by mutableStateOf(false)
        private set
    var authError by mutableStateOf<String?>(null)
        private set
    var accountNotice by mutableStateOf<String?>(null)
        private set

    /** The signed-in account cannot use this device's locally bound library. */
    var accountSwitchRequired by mutableStateOf(false)
        private set

    /** Set once the recovery link has been exchanged; the UI asks for a new password. */
    var passwordResetReady by mutableStateOf(false)
        private set
    var passwordResetBusy by mutableStateOf(false)
        private set
    private var passwordRecoveryJob: Job? = null

    val playerState = graph.player.state
    val youtubeStatus = graph.youtube.status
    val youtubeDiagnostic = graph.youtube.diagnostic
    val settings = graph.settings.settings
    val artworkLoader = graph.artwork
    val platformName = graph.platformName
    val dataDirectory = graph.dataDirectory
    val appVersion = graph.appVersion

    /** True while the Reset app data flow is closing stores and deleting files. */
    var resettingAppData by mutableStateOf(false)
        private set
    var resetAppDataError by mutableStateOf<String?>(null)
        private set
    var resetAppDataNotice by mutableStateOf<String?>(null)
        private set

    /** Cloud-only reset state; local library and sign-in stay intact. */
    var cloudResetBusy by mutableStateOf(false)
        private set
    var cloudResetError by mutableStateOf<String?>(null)
        private set
    var cloudResetNotice by mutableStateOf<String?>(null)
        private set

    private var searchJob: Job? = null
    private var addToPlaylistJob: Job? = null
    private var volumePersistJob: Job? = null
    private var layoutPersistJob: Job? = null
    private var toastJob: Job? = null
    private var lastSessionSignature: String? = null
    private var lastSessionBucket: Long = -1L
    private var homeJob: Job? = null
    private var libraryRefreshStarted = false
    private var adminRefreshJob: Job? = null
    private var adminRefreshedFor: String? = null
    private var adminRefreshedAt = 0L
    private var fcmRegistrationJob: Job? = null
    private var registeredFcmKey: String? = null
    private var lastReportedAndroidInstall: Boolean? = null

    /**
     * Decode the paint-sized Home cache on a worker as soon as the view model
     * exists, so the first composition can already contain real shelves. The
     * full library and network refresh still happen afterwards.
     */
    private val homeCacheWarmup: Deferred<HomeShelfCache?> = scope.async(Dispatchers.Default) {
        val cached = withContext(graph.io) {
            runCatching {
                graph.library.readCache(HOME_CACHE_KEY)
                    ?.let { homeCacheJson.decodeFromString<HomeShelfCache>(it) }
            }.getOrNull()
        }
        if (cached != null) {
            shelves = cached.discovery
            personalShelves = cached.personal
            mixedForYou = cached.mixed
            homeLoading = false
        }
        cached
    }

    private var screenTrackingReady = false

    /**
     * Firebase rejects screen_view while the process is still backgrounded,
     * which is where Application startup runs. The Activity calls this once it
     * is resumed, so the first destination is recorded at the right time.
     */
    fun trackCurrentScreen() {
        if (screenTrackingReady) return
        screenTrackingReady = true
        graph.analytics.logScreenView(route.screenName())
    }

    init {
        graph.updates.start()
        scope.launch {
            graph.settings.load()
            val loaded = graph.settings.settings.value
            market = loaded.market
            spotifyLinkInput = loaded.spotifyLinkDraft
            compactSidebar = loaded.compactSidebar
            pinnedPlaylistIds = loaded.pinnedPlaylistIds
            leftPanelWidth = loaded.leftPanelWidth
            rightPanelWidth = loaded.rightPanelWidth
            rightPanelVisible = loaded.showRightPanel
            graph.player.setVolume(loaded.volume)
            graph.player.setAutoplayEnabled(loaded.autoplayEnabled)
            // Home owns the local database during startup; full library hydration
            // and playback restoration wait until its local snapshot is applied.
            loadHome()
            launch {
                // Older imports saved rows without a length. Fill them from the
                // provider once per launch until every saved track has one.
                delay(1_500)
                backfillMissingDurations()
            }
            launch {
                // These are useful but not needed for the first home frame.
                delay(500)
                recentSearches = runCatching {
                    withContext(graph.io) { graph.library.searchHistory(8).map { it.query } }
                }.getOrDefault(emptyList())
            }
            launch {
                // Restoring the queue resolves a stream and grows the Media3
                // session; keep that work off the cold-start path.
                delay(900)
                val restoredSession = withContext(graph.io) {
                    runCatching { graph.playbackSession.load() }.getOrNull()
                }
                if (restoredSession != null) graph.player.restoreSession(restoredSession)
                startPlaybackSessionPersistence()
            }

            launch {
                graph.settings.settings
                    .map { Triple(it.market, it.autoplayEnabled, it.syncSearchHistory) }
                    .distinctUntilChanged()
                    .collect { (remoteMarket, remoteAutoplay, _) ->
                        val marketChanged = market != remoteMarket
                        market = remoteMarket
                        if (graph.player.state.value.autoplayEnabled != remoteAutoplay) {
                            graph.player.setAutoplayEnabled(remoteAutoplay)
                        }
                        if (marketChanged) {
                            loadHome()
                            if (homeCategory != HomeCategory.ALL) loadCategory(homeCategory)
                            if (route == Route.Search && searchQuery.length >= 2) performSearch(searchQuery)
                        }
                    }
            }
            launch {
                graph.settings.settings
                    .map { it.pinnedPlaylistIds }
                    .distinctUntilChanged()
                    .collect { pinnedPlaylistIds = it }
            }
            launch {
                graph.auth.state.collect { state ->
                    if (state !is AccountState.Restoring) {
                        reportAndroidInstall(state is AccountState.SignedIn)
                    }
                    if (state is AccountState.SignedIn) {
                        registerPendingFcmToken()
                        if (state.user.isAdmin) refreshDeveloperChoiceAdmin()
                    } else if (state is AccountState.SignedOut) {
                        // Keep guest devices reachable after logout, and move this
                        // device's token out of the old account.
                        registeredFcmKey = null
                        registerPendingFcmToken()
                    }
                }
            }
            launch {
                graph.sync.events.collect {
                    refreshLibrary()
                    when (val current = route) {
                        Route.Home -> loadHome()
                        is Route.PlaylistRoute -> loadPlaylist(current.id)
                        else -> Unit
                    }
                    recentSearches = runCatching {
                        withContext(graph.io) { graph.library.searchHistory(8).map { it.query } }
                    }.getOrDefault(recentSearches)
                }
            }

            launch {
                delay(1200)
                graph.auth.restore()
                if (graph.auth.state.value is AccountState.SignedIn && !graph.sync.claimLocalLibrary()) {
                    runCatching { graph.auth.signOut() }
                    graph.auth.clearLocalSession()
                    accountSwitchRequired = true
                    authError = "This device's local library is linked to a different account. Switch accounts to remove it from this device, or sign in with the account that owns it."
                }
                graph.sync.start()
            }
        }
        scope.launch {
            graph.player.state
                .map { it.current }
                .distinctUntilChanged()
                .collectLatest { track ->
                    accent = RevibeColors.Accent
                    nowPlayingExpanded = false
                    lyrics = null
                    artistKnowledge = null
                    currentArtworkUrl = track?.artworkUrl
                    currentArtworkTrackId = track?.id
                    if (track == null) return@collectLatest
                    launch { loadAccent(track) }
                    launch { loadLyrics(track) }
                    launch { loadKnowledge(track) }
                    launch { loadProviderArtwork(track) }
                }
        }
    }

    // ---------------------------------------------------------------- navigation

    fun navigate(next: Route) {
        if (next == route) return
        backStack = backStack + route
        forwardStack = emptyList()
        route = next
        onRouteEntered(next)
    }

    fun goBack() {
        val previous = backStack.lastOrNull() ?: return
        forwardStack = forwardStack + route
        backStack = backStack.dropLast(1)
        route = previous
        onRouteEntered(previous)
    }

    fun goForward() {
        val next = forwardStack.lastOrNull() ?: return
        backStack = backStack + route
        forwardStack = forwardStack.dropLast(1)
        route = next
        onRouteEntered(next)
    }

    private fun onRouteEntered(route: Route) {
        // Before the first resume the event would be dropped; trackCurrentScreen
        // records the destination that is actually on screen instead.
        if (screenTrackingReady) graph.analytics.logScreenView(route.screenName())
        // The picker belongs to one playlist and must not follow the user elsewhere.
        if (route !is Route.PlaylistRoute || route.id != addToPlaylistPlaylistId) {
            clearAddToPlaylist()
        }
        when (route) {
            Route.Home -> loadHome()
            Route.Library -> {
                scope.launch { refreshLibrary() }
                refreshDeveloperChoiceAdmin()
            }
            Route.Liked -> scope.launch { refreshLibrary() }
            Route.Local -> scope.launch { refreshLocal() }
            Route.Settings -> Unit
            Route.Account -> scope.launch {
                graph.sync.refreshStatus()
                refreshImportHistory()
            }
            Route.SpotifyAccount -> Unit
            Route.Admin -> refreshDeveloperChoiceAdmin(force = true)
            Route.Search -> Unit
            is Route.AlbumRoute -> loadAlbum(route.id)
            is Route.ArtistRoute -> loadArtist(route.id)
            is Route.PlaylistRoute -> loadPlaylist(route.id)
            is Route.DeveloperChoiceRoute -> loadDeveloperChoice(route.id)
        }
    }

    fun openAlbum(album: Album) {
        // Older builds stored playlists in the album table. Drop that row as soon as
        // the playlist is opened again so it stops showing under Albums.
        if (album.isPlaylist && likedAlbums.any { it.id == album.id }) {
            scope.launch {
                withContext(graph.io) { runCatching { graph.library.toggleLikedAlbum(album) } }
                likedAlbums = likedAlbums.filterNot { it.id == album.id }
            }
        }
        navigate(Route.AlbumRoute(album.id))
    }

    fun openArtist(artistId: String?) {
        artistId ?: return
        navigate(Route.ArtistRoute(artistId))
    }

    fun openPlaylist(playlistId: String) {
        navigate(Route.PlaylistRoute(playlistId))
    }

    fun navigateToAlbumId(albumId: String?) {
        if (albumId != null) navigate(Route.AlbumRoute(albumId))
    }

    /**
     * Opens the playlist, album or library view the current track was started from.
     * Falls back to the track's own album so the player title also works for
     * search results and home shelves, which do not carry a playlist id.
     */
    fun openPlayingContext() {
        val state = playerState.value
        val track = state.current ?: return
        val playlistId = playingPlaylistId
        val albumId = playingAlbumId
        when {
            playlistId != null -> navigate(Route.PlaylistRoute(playlistId))
            albumId != null -> navigate(Route.AlbumRoute(albumId))
            state.contextName == "Liked Songs" -> openLiked()
            state.contextName == "Local files" -> openLocal()
            track.albumId != null -> navigate(Route.AlbumRoute(track.albumId))
            track.artistId != null -> openArtist(track.artistId)
            else -> showToast("This song isn't part of an album or playlist")
        }
    }

    fun openLiked() = navigate(Route.Liked)
    fun openAuthModal() {
        authStartSignUp = false
        showAuthModal = true
    }

    fun openSignUp() {
        authStartSignUp = true
        showAuthModal = true
    }

    fun closeAuthModal() {
        if (!authBusy) showAuthModal = false
    }

    fun openLocal() = navigate(Route.Local)
    fun openSettings() = navigate(Route.Settings)
    fun openAccount() = navigate(Route.Account)
    fun openAdmin() = navigate(Route.Admin)
    fun openHome() = navigate(Route.Home)
    fun openSearch() = navigate(Route.Search)

    // --------------------------------------------------------------------- home

    private fun loadHome() {
        homeLoading = true
        homeError = null
        val currentMarket = graph.settings.settings.value.market

        homeJob?.cancel()
        homeJob = scope.launch {
            // The public shelf is fetched independently so a slow catalog never
            // delays Developer's Choice, and a shelf failure never blanks Home.
            launch { runCatching { graph.developerChoice.refresh() } }
            // Previously fetched shelves paint on the first frame; the network
            // refresh below replaces them without blanking the page.
            val cached = homeCacheWarmup.await()
                ?.takeIf { it.market.equals(currentMarket, ignoreCase = true) }
            if (cached != null) {
                shelves = cached.discovery
                personalShelves = cached.personal
                mixedForYou = cached.mixed
                indiaHits = cached.india
                homeLoading = false
            }

            // Catalog and local reads run together. The local snapshot is applied
            // as soon as it lands instead of waiting for the slowest network shelf.
            val discoveryTask = async {
                runCatching { loadDiscoveryShelves(currentMarket) }.getOrDefault(emptyList())
            }
            val indiaTask = async { loadIndiaHits(currentMarket) }
            val local = withContext(graph.io) {
                runCatching {
                    HomeLocalData(
                        activity = graph.library.activity(),
                        recent = graph.library.recentlyPlayed(12),
                        history = graph.library.recentHistory(24),
                        followed = graph.library.followedArtists(),
                        playlists = graph.library.playlists(),
                        recentPlaylists = graph.library.recentlyPlayedPlaylists(8),
                    )
                }.getOrNull()
            }

            val plan = local?.let {
                HomepageSectionManager.plan(
                    it.activity,
                    it.recent.isNotEmpty() || it.recentPlaylists.isNotEmpty(),
                )
            } ?: HomepageSectionManager.plan(UserActivitySnapshot(), false)

            if (local != null) {
                activity = local.activity
                maturity = plan.maturity
                homePlan = plan
                recentTracks = local.recent
                recentHistory = local.history
                followedArtistCards = local.followed
                playlists = local.playlists
                recentlyPlayedPlaylists = local.recentPlaylists
                val hasVisibleLocal = local.playlists.isNotEmpty() ||
                    local.recent.isNotEmpty() ||
                    local.recentPlaylists.isNotEmpty() ||
                    local.history.isNotEmpty()
                if (cached != null || hasVisibleLocal) homeLoading = false

                // Library hydration must not compete with Home's startup reads.
                if (!libraryRefreshStarted) {
                    libraryRefreshStarted = true
                    refreshLibrary()
                }
            }

            val mixedTask = local?.let { snapshot ->
                async {
                    runCatching {
                        loadMixedForYou(
                            snapshot.history.map { it.track }.ifEmpty { snapshot.recent },
                        )
                    }.getOrNull()
                }
            }

            val discovery = discoveryTask.await()
            val india = indiaTask.await()
            val mixed = mixedTask?.await()
            if (india != null) indiaHits = india
            if (mixed != null) mixedForYou = mixed
            val personal = if (local != null) {
                runCatching { loadPersonalShelves(local.activity, plan, currentMarket) }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }

            if (discovery.isNotEmpty()) shelves = discovery
            if (personal.isNotEmpty()) personalShelves = personal
            homeLoading = false
            if (shelves.isEmpty() && personalShelves.isEmpty() && mixedForYou == null && indiaHits == null) {
                homeError = "The catalog did not return anything. Check your connection and try again."
            } else {
                homeError = null
            }

            if (discovery.isNotEmpty() || personal.isNotEmpty() || mixedForYou != null || indiaHits != null) {
                // Keep this small enough to decode during the first frame. The
                // next network refresh restores the complete shelf set.
                val payload = HomeShelfCache(
                    market = currentMarket,
                    discovery = shelves.take(3).map { shelf ->
                        shelf.copy(items = shelf.items.take(10))
                    },
                    personal = personalShelves.take(2).map { shelf ->
                        shelf.copy(items = shelf.items.take(10))
                    },
                    mixed = mixedForYou?.let { shelf ->
                        shelf.copy(items = shelf.items.take(10))
                    },
                    india = indiaHits?.copy(items = indiaHits?.items.orEmpty().take(10)),
                    savedAt = System.currentTimeMillis(),
                )
                withContext(graph.io) {
                    runCatching {
                        graph.library.writeCache(HOME_CACHE_KEY, homeCacheJson.encodeToString(payload))
                    }
                }
            }
        }
    }

    private suspend fun loadDiscoveryShelves(market: String, category: HomeCategory = HomeCategory.ALL): List<Shelf> = coroutineScope {
        seedShelves(market, category).map { (query, title) ->
            async {
                val albums = runCatching {
                    if (query == BOLLYWOOD_NOW_QUERY) {
                        loadBollywoodRightNow(market)
                    } else {
                        graph.catalog.shelfAlbums(query, market, 14)
                    }
                }.getOrDefault(emptyList())
                if (albums.isEmpty()) {
                    null
                } else {
                    Shelf(
                        id = query,
                        title = title,
                        subtitle = "From the catalog",
                        items = albums.map { it.toMediaItem() },
                    )
                }
            }
        }.awaitAll().filterNotNull()
    }

    /**
     * "Bollywood, right now" should only contain albums and playlists with a
     * substantial track list. Search metadata is not trusted; every candidate
     * is checked against its real detail page before it reaches the shelf.
     */
    private suspend fun loadBollywoodRightNow(market: String): List<Album> {
        val results = runCatching { graph.catalog.search(BOLLYWOOD_NOW_QUERY, market) }
            .getOrNull() ?: return emptyList()
        val candidates = (results.albums + results.playlists).distinctBy { it.id }
        return graph.catalog.albumsWithMoreThanTracks(candidates, minExclusive = 15, market = market)
            .take(14)
    }

    /**
     * A signed-out "Mixed for you" shelf: one card per recent artist seed, each
     * backed by the real RDAMVM<videoId> radio queue from YouTube Music.
     */
    private suspend fun loadMixedForYou(history: List<Track>): Shelf? {
        val mixes = runCatching { graph.youtube.mixesForHistory(history) }
            .getOrDefault(emptyList())
        if (mixes.isEmpty()) return null
        return Shelf(
            id = "mixed-for-you",
            title = "Mixed for you",
            subtitle = "My Mix, built from your recent listening",
            items = mixes.map { it.toMediaItem() },
        )
    }

    /**
     * Personal shelves are provider results for artists that actually appear in
     * the user's history. Top mixes keep their real provider tracks. No item is
     * invented, and an empty provider response omits the shelf.
     */
    private suspend fun loadPersonalShelves(
        activity: UserActivitySnapshot,
        plan: HomepagePlan,
        market: String,
    ): List<Shelf> = coroutineScope {
        if (HomepageSectionKind.TOP_MIXES !in plan.sections) return@coroutineScope emptyList()
        val artists = activity.topArtists.take(3).map { it.artist }
        if (artists.isEmpty()) return@coroutineScope emptyList()

        data class ArtistPicks(val artist: String, val tracks: List<Track>)

        val perArtist = artists.map { artist ->
            async {
                val tracks = runCatching { graph.catalog.shelfTracks(artist, market, 12) }
                    .getOrDefault(emptyList())
                    .filter { it.artist.contains(artist, ignoreCase = true) }
                    .distinctBy { it.id }
                ArtistPicks(artist, tracks)
            }
        }.awaitAll()

        perArtist.mapNotNull { picks ->
            if (picks.tracks.isEmpty()) {
                null
            } else {
                Shelf(
                    id = "artist:${picks.artist}",
                    title = "Because you listen to ${picks.artist}",
                    subtitle = "More from an artist in your history",
                    items = picks.tracks.take(14).map { it.toMediaItem() },
                )
            }
        }
    }

    /** The real YouTube Music editorial shelf, located by its provider header. */
    private suspend fun loadIndiaHits(market: String): Shelf? {
        val hits = runCatching { graph.catalog.officialIndiaHits(market) }
            .getOrDefault(emptyList())
        if (hits.isEmpty()) return null
        return Shelf(
            id = "india-biggest-hits",
            title = "India's biggest hits",
            subtitle = "Music that's hot and happening",
            items = hits.take(14).map { it.toMediaItem() },
        )
    }

    /** Real first-play action: a discovery album, then real history, then a prompt. */
    fun playFirstDiscovery() {
        val album = shelves.firstOrNull()?.items?.firstOrNull()?.album
        if (album != null) {
            playAlbumById(album.id)
            return
        }
        val track = recentTracks.firstOrNull()
        if (track != null) {
            play(track, recentTracks, "Recently played")
            return
        }
        showToast("Search for a song to start")
    }

    fun removeRecentSong(trackId: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.removeTrackHistory(trackId) } }
            refreshRecentEntries()
        }
    }

    fun removeRecentAlbum(albumId: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.removeAlbumHistory(albumId) } }
            refreshRecentEntries()
        }
    }

    fun removeRecentPlaylist(playlistId: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.clearPlaylistPlay(playlistId) } }
            refreshRecentEntries()
        }
    }

    private suspend fun refreshRecentEntries() {
        val local = withContext(graph.io) {
            runCatching {
                HomeLocalData(
                    activity = graph.library.activity(),
                    recent = graph.library.recentlyPlayed(12),
                    history = graph.library.recentHistory(24),
                    followed = graph.library.followedArtists(),
                    playlists = graph.library.playlists(),
                    recentPlaylists = graph.library.recentlyPlayedPlaylists(8),
                )
            }.getOrNull()
        } ?: return
        activity = local.activity
        recentTracks = local.recent
        recentHistory = local.history
        followedArtistCards = local.followed
        playlists = local.playlists
        recentlyPlayedPlaylists = local.recentPlaylists
        val plan = HomepageSectionManager.plan(
            local.activity,
            local.recent.isNotEmpty() || local.recentPlaylists.isNotEmpty(),
        )
        maturity = plan.maturity
        homePlan = plan
    }

    fun refreshHome() {
        if (homeCategory == HomeCategory.ALL) {
            loadHome()
        } else {
            loadCategory(homeCategory)
        }
    }

    fun selectHomeCategory(category: HomeCategory) {
        if (category == homeCategory) return
        homeCategory = category
        if (category == HomeCategory.ALL) {
            categoryShelves = emptyList()
            categoryLoading = false
            categoryError = null
        } else {
            loadCategory(category)
        }
    }

    private fun loadCategory(category: HomeCategory) {
        categoryLoading = true
        categoryError = null
        val market = graph.settings.settings.value.market
        scope.launch {
            runCatching { loadDiscoveryShelves(market, category) }
                .onSuccess { shelves ->
                    if (homeCategory != category) return@onSuccess
                    categoryShelves = shelves
                    categoryLoading = false
                    if (shelves.isEmpty()) {
                        categoryError = "No ${category.label} shelves came back from the catalog."
                    }
                }
                .onFailure { error ->
                    if (homeCategory != category) return@onFailure
                    categoryShelves = emptyList()
                    categoryLoading = false
                    categoryError = error.message ?: "Could not reach the music catalog."
                }
        }
    }

    private fun seedShelves(market: String, category: HomeCategory = HomeCategory.ALL): List<Pair<String, String>> = when (category) {
        HomeCategory.BOLLYWOOD -> listOf(
            "bollywood hits" to "Bollywood, right now",
            "best of arijit singh" to "Arijit Singh essentials",
        )
        HomeCategory.GLOBAL_POP -> listOf(
            "best english songs" to "Best English songs",
            "english pop hits" to "Western pop hits",
        )
        HomeCategory.INDIE -> listOf(
            if (market.uppercase() == "IN") "hindi indie" to "Hindi indie" else "indie hits" to "Indie discoveries",
            "indie" to "Indie essentials",
        )
        HomeCategory.NINETIES -> listOf(
            if (market.uppercase() == "IN") "90s bollywood songs" to "90s Bollywood" else "90s hits" to "90s throwbacks",
            "90s music hits" to "Songs from the 90s",
        )
        HomeCategory.PUNJABI -> listOf(
            "punjabi hits" to "Punjabi, right now",
            "latest punjabi songs" to "New Punjabi",
        )
        HomeCategory.LOFI -> listOf(
            "lofi chill" to "Lo-fi focus",
            "lofi sleep" to "Lo-fi to unwind",
        )
        HomeCategory.ALL -> seedAllShelves(market)
    }

    private fun seedAllShelves(market: String): List<Pair<String, String>> {
        val marketShelves = when (market.uppercase()) {
            "IN" -> listOf(
                "bollywood hits" to "Bollywood, right now",
                "punjabi pop" to "Punjabi heat",
                "hindi indie" to "Hindi indie",
                "lofi chill" to "Lo-fi focus",
                "arijit singh" to "Arijit Singh essentials",
            )
            "US" -> listOf(
                "pop hits" to "Pop, right now",
                "hip hop" to "Hip-hop heat",
                "indie" to "Indie discoveries",
                "lofi chill" to "Lo-fi focus",
                "country" to "Country picks",
            )
            "GB" -> listOf(
                "uk pop" to "UK pop, right now",
                "british indie" to "British indie",
                "hip hop" to "Hip-hop heat",
                "lofi chill" to "Lo-fi focus",
                "electronic" to "Electronic picks",
            )
            else -> listOf(
                "pop hits" to "Pop, right now",
                "hip hop" to "Hip-hop heat",
                "indie" to "Indie discoveries",
                "lofi chill" to "Lo-fi focus",
                "rock" to "Rock essentials",
            )
        }
        // InnerTubeX search powers these shelves; they are omitted automatically when a query
        // returns no real albums.
        return marketShelves + listOf(
            "trending songs" to "Trending songs",
            "top remixes" to "Top remixes",
            "global hits" to "Global hits",
            "india top hits" to "India top hits",
        )
    }

    private suspend fun loadAccent(track: Track) {
        loadAccentForUrl(track.artworkUrl ?: track.localPath)
    }

    private suspend fun loadAccentForUrl(url: String?) {
        withContext(graph.io) {
            val palette = runCatching { graph.artwork.load(url?.let(::artworkColorSourceUrl), 96) }.getOrNull()
            if (palette != null) {
                accent = palette.dominantColor
            }
        }
    }

    private suspend fun loadLyrics(track: Track) {
        lyricsLoading = true
        lyrics = withContext(graph.io) {
            runCatching { graph.lyrics.lyricsFor(track) }.getOrNull()
        }
        lyricsLoading = false
    }

    private suspend fun loadKnowledge(track: Track) {
        val knowledge = withContext(graph.io) {
            runCatching { graph.catalog.artistKnowledge(track.artist) }.getOrNull()
        }
        artistKnowledge = knowledge
    }

    /** Only fills a missing cover; catalog artwork is never replaced. */
    private suspend fun loadProviderArtwork(track: Track) {
        if (!track.artworkUrl.isNullOrBlank() || track.isArchived) return
        val resolved = withContext(graph.io) {
            runCatching { graph.artworkResolver.resolve(track) }.getOrNull()
        }
        if (!resolved.isNullOrBlank() && playerState.value.current?.id == track.id) {
            currentArtworkUrl = resolved
            currentArtworkTrackId = track.id
            // Theme now follows the provider cover, not the old placeholder.
            loadAccentForUrl(resolved)
        }
    }

    fun retryLyrics() {
        val track = playerState.value.current ?: return
        lyrics = null
        scope.launch { loadLyrics(track) }
    }

    fun shiftLyricsOffset(deltaMs: Long) {
        lyricsOffsetMs = (lyricsOffsetMs + deltaMs).coerceIn(-10_000L, 10_000L)
    }

    // -------------------------------------------------------------------- search

    fun onSearchQueryChange(query: String) {
        searchQuery = query
        searchJob?.cancel()
        searchError = null
        if (query.trim().length < 2) {
            searchResults = null
            searchLoading = false
            return
        }
        searchJob = scope.launch {
            delay(380)
            performSearch(query)
        }
    }

    fun submitSearch(query: String = searchQuery) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchQuery = trimmed
        searchJob?.cancel()
        searchJob = scope.launch { performSearch(trimmed) }
    }

    fun searchGenre(term: String) {
        searchQuery = term
        navigate(Route.Search)
        submitSearch(term)
    }

    private suspend fun performSearch(query: String) {
        navigate(Route.Search)
        searchLoading = true
        searchMoreLoading = false
        searchError = null
        val currentMarket = graph.settings.settings.value.market
        try {
            val results = withContext(graph.io) { graph.catalog.search(query, currentMarket) }
            searchResults = results
            searchLoading = false
            if (!results.isEmpty) {
                graph.analytics.trackSearchPerformed(
                    results.tracks.size + results.albums.size +
                        results.artists.size + results.playlists.size,
                )
                recentSearches = (listOf(query) + recentSearches).distinct().take(8)
                runCatching {
                    withContext(graph.io) { graph.library.recordSearch(query) }
                    recentSearches = graph.library.searchHistory(8).map { it.query }
                }
            }
        } catch (error: CancellationException) {
            // A newer query superseded this one; never surface this as a search error.
            throw error
        } catch (error: Exception) {
            searchError = error.message ?: "Search failed."
            searchLoading = false
            // The query never reaches Crashlytics; only the failure shape does.
            graph.analytics.recordNonFatal(
                RuntimeException("Search failed (${error::class.simpleName ?: "unknown"})"),
                mapOf(
                    "screen" to "search",
                    "error_type" to (error::class.simpleName ?: "unknown"),
                ),
            )
        }
    }

    fun selectSearchTab(index: Int) { searchTab = index }

    /** Appends the next provider page for the tab currently on screen. */
    fun loadMoreSearch() {
        if (searchMoreLoading) return
        val results = searchResults ?: return
        val kind = currentSearchKind ?: return
        val token = results.continuations.tokenFor(kind) ?: return
        val query = searchQuery
        val market = graph.settings.settings.value.market
        searchMoreLoading = true
        scope.launch {
            try {
                val page = withContext(graph.io) {
                    graph.catalog.searchPage(query, market, kind, token, 24)
                }
                val current = searchResults
                if (current == null || searchQuery != query) return@launch
                searchResults = current.copy(
                    tracks = if (page.tracks.isEmpty()) current.tracks
                    else (current.tracks + page.tracks).distinctBy { it.id },
                    albums = if (page.albums.isEmpty()) current.albums
                    else (current.albums + page.albums).distinctBy { it.id },
                    artists = if (page.artists.isEmpty()) current.artists
                    else (current.artists + page.artists).distinctBy { it.id },
                    playlists = if (page.playlists.isEmpty()) current.playlists
                    else (current.playlists + page.playlists).distinctBy { it.id },
                    continuations = current.continuations.withToken(
                        kind,
                        if (page.isEmpty) null else page.next,
                    ),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Stop the footer from retrying the same failed token on every frame.
                searchResults = searchResults?.copy(
                    continuations = searchResults?.continuations?.withToken(kind, null)
                        ?: results.continuations.withToken(kind, null),
                )
                showToast("Could not load more results")
            } finally {
                searchMoreLoading = false
            }
        }
    }
    fun selectLibraryTab(index: Int) { libraryTab = index }

    // ------------------------------------------------------------------ library

    /**
     * Repairs library rows that were saved without a duration. Playlist groups
     * cost one provider request; the rest are looked up individually with
     * bounded concurrency, so startup is never blocked by this work.
     */
    private suspend fun backfillMissingDurations() {
        val missing = withContext(graph.io) {
            runCatching { graph.library.tracksMissingDuration(80) }.getOrDefault(emptyList())
        }
        if (missing.isEmpty()) return
        val resolved = runCatching { graph.youtube.durationsFor(missing) }.getOrDefault(emptyMap())
        val updated = missing.mapNotNull { track ->
            resolved[track.id]?.takeIf { it > 0 }?.let { track.copy(durationMs = it) }
        }
        if (updated.isEmpty()) return
        withContext(graph.io) { runCatching { graph.library.upsertTracks(updated) } }

        val byId = updated.associateBy { it.id }
        likedTracks = likedTracks.map { byId[it.id] ?: it }
        recentTracks = recentTracks.map { byId[it.id] ?: it }
        recentHistory = recentHistory.map { played ->
            byId[played.track.id]?.let { played.copy(track = it) } ?: played
        }
        albumDetail = albumDetail?.let { detail ->
            detail.copy(tracks = detail.tracks.map { byId[it.id] ?: it })
        }
        playlistDetail = playlistDetail?.let { detail ->
            detail.copy(
                tracks = detail.tracks.map { byId[it.id] ?: it },
                entries = detail.entries.map { entry ->
                    byId[entry.track.id]?.let { entry.copy(track = it) } ?: entry
                },
            )
        }
    }

    fun refreshLibrary() {
        scope.launch {
            withContext(graph.io) {
                runCatching {
                    val likes = graph.library.likedTracks()
                    val ids = graph.library.likedIds()
                    val lists = graph.library.playlists()
                    // Older Android builds saved a searched playlist through the
                    // album heart. Those rows render as albums and duplicate the
                    // playlist, so drop them while loading the library.
                    val albums = graph.library.likedAlbums().filterNot { album ->
                        val stalePlaylistCopy = album.id.startsWith("ytm:playlist:")
                        if (stalePlaylistCopy) runCatching { graph.library.toggleLikedAlbum(album) }
                        stalePlaylistCopy
                    }
                    val artists = graph.library.followedArtists()
                    val covers = loadPlaylistCovers(lists)
                    LibrarySnapshot(likes, ids, lists, albums, artists, covers)
                }
            }.onSuccess { snapshot ->
                likedTracks = snapshot.likedTracks
                likedIds = snapshot.likedIds
                playlists = snapshot.playlists
                likedAlbums = snapshot.likedAlbums
                followedArtists = snapshot.followedArtists
                playlistCollageArtworks = snapshot.playlistCovers
                if (isAdmin) refreshDeveloperChoiceAdmin()
            }
        }
    }

    fun isLiked(trackId: String): Boolean = trackId in likedIds

    fun toggleLike(track: Track) {
        scope.launch {
            val result = withContext(graph.io) { runCatching { graph.library.toggleLike(track) } }
            val nowLiked = result.getOrDefault(false)
            likedIds = if (nowLiked) likedIds + track.id else likedIds - track.id
            likedTracks = withContext(graph.io) { runCatching { graph.library.likedTracks() }.getOrDefault(likedTracks) }
            result.onSuccess { graph.analytics.trackTrackLiked(it) }
            showToast(if (nowLiked) "Added to Liked Songs" else "Removed from Liked Songs")
        }
    }

    fun toggleLikedAlbum(album: Album) {
        scope.launch {
            val nowLiked = withContext(graph.io) { runCatching { graph.library.toggleLikedAlbum(album) }.getOrDefault(false) }
            likedAlbums = if (nowLiked) listOf(album) + likedAlbums else likedAlbums.filterNot { it.id == album.id }
            showToast(if (nowLiked) "Saved to your library" else "Removed from your library")
        }
    }

    fun toggleFollowArtist(artist: Artist) {
        scope.launch {
            val nowFollowing = withContext(graph.io) { runCatching { graph.library.toggleFollowArtist(artist) }.getOrDefault(false) }
            followedArtists = if (nowFollowing) listOf(artist) + followedArtists else followedArtists.filterNot { it.id == artist.id }
            artistDetail = artistDetail?.let {
                if (it.artist.id == artist.id) it.copy(artist = it.artist) else it
            }
            showToast(if (nowFollowing) "Following ${artist.name}" else "Unfollowed ${artist.name}")
        }
    }

    fun isArtistFollowed(artistId: String): Boolean = followedArtists.any { it.id == artistId }
    fun isAlbumLiked(albumId: String): Boolean = likedAlbums.any { it.id == albumId }

    /** True when a catalog playlist was already copied into the library by name. */
    fun isPlaylistSaved(name: String): Boolean =
        playlists.any { it.name.equals(name.trim(), ignoreCase = true) }

    /**
     * Saves a catalog playlist into the library as a real playlist with its songs,
     * instead of a liked album. Tapping again removes the saved playlist.
     */
    fun toggleSavedPlaylist(detail: AlbumDetail) {
        val title = detail.album.title.trim()
        if (title.isEmpty()) return
        val existing = playlists.firstOrNull { it.name.equals(title, ignoreCase = true) }
        if (existing != null) {
            scope.launch {
                withContext(graph.io) { runCatching { graph.library.deletePlaylist(existing.id) } }
                playlists = playlists.filterNot { it.id == existing.id }
                showToast("Removed \"${existing.name}\" from your library")
            }
            return
        }
        if (importingPlaylist) return
        if (detail.tracks.isEmpty()) {
            showToast("This playlist has no songs to save")
            return
        }
        importingPlaylist = true
        scope.launch {
            try {
                val playlist = withContext(graph.io) { graph.library.createPlaylist(title) }
                var added = 0
                detail.tracks.forEach { track ->
                    val ok = withContext(graph.io) {
                        runCatching { graph.library.addToPlaylist(playlist.id, track) }.getOrDefault(false)
                    }
                    if (ok) added++
                }
                playlists = withContext(graph.io) {
                    runCatching { graph.library.playlists() }.getOrDefault(playlists + playlist)
                }
                graph.analytics.trackPlaylistCreated(AnalyticsSources.CATALOG_PLAYLIST, added)
                showToast("Saved \"${playlist.name}\" to your library")
            } catch (error: Exception) {
                showToast("Could not save the playlist: ${error.message ?: "unknown error"}")
            } finally {
                importingPlaylist = false
            }
        }
    }

    fun createPlaylist(name: String) {
        scope.launch {
            val playlist = withContext(graph.io) { runCatching { graph.library.createPlaylist(name) }.getOrNull() }
            if (playlist != null) {
                playlists = playlists + playlist
                showCreatePlaylist = false
                graph.analytics.trackPlaylistCreated(AnalyticsSources.USER, 0)
                showToast("Created \"${playlist.name}\"")
                navigate(Route.PlaylistRoute(playlist.id))
            } else {
                showToast("Could not create the playlist")
            }
        }
    }

    /** Copies a YouTube Music playlist into Revibe's own SQLite-backed playlist store. */
    fun importYouTubePlaylist(detail: AlbumDetail) {
        if (importingPlaylist) return
        if (detail.tracks.isEmpty()) {
            showToast("This playlist has no tracks to import")
            return
        }
        importingPlaylist = true
        scope.launch {
            try {
                val playlist = withContext(graph.io) {
                    graph.library.createPlaylist(detail.album.title)
                }
                var added = 0
                detail.tracks.forEach { track ->
                    val ok = withContext(graph.io) { runCatching { graph.library.addToPlaylist(playlist.id, track) }.getOrDefault(false) }
                    if (ok) added++
                }
                playlists = withContext(graph.io) { runCatching { graph.library.playlists() }.getOrDefault(playlists) }
                graph.analytics.trackPlaylistCreated(AnalyticsSources.YOUTUBE_IMPORT, added)
                showToast("Imported $added tracks into \"${playlist.name}\"")
                navigate(Route.PlaylistRoute(playlist.id))
            } catch (error: Exception) {
                showToast("Could not import the playlist: ${error.message ?: "unknown error"}")
            } finally {
                importingPlaylist = false
            }
        }
    }

    // ------------------------------------------------------------------ imports

    /**
     * Opens the Spotify import screen. A signed-in session lands on the import
     * page with Browse and Sign out; playlists load only after the user chooses
     * Browse. `focusLink` is true for the "Import playlist" entry point, which
     * lands on the public link form instead.
     */
    fun beginSpotifyAccountImport(focusLink: Boolean = false) {
        clearSpotifyAccountImport()
        spotifyLinkEntry = focusLink
        lookupSpotifyLink(spotifyLinkInput)
        navigate(Route.SpotifyAccount)
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectProgress = ImportProgress("Restoring Spotify session")
            try {
                graph.spotify.restorePersistedSession()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "Could not restore the Spotify session."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    /** Android path: the WebView harvested the token Spotify's page minted. */
    fun signInSpotify(session: com.revibe.spotify.SpotifyBrowserSession) {
        if (spotifyDirectBusy) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectError = null
            spotifyDirectProgress = ImportProgress("Signing in to Spotify")
            try {
                graph.spotify.authenticate(session)
                loadSpotifyPlaylistsNow()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "Spotify sign-in failed."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    /** Desktop path: opens Spotify's login page in the bundled WebView2 helper. */
    fun signInSpotifyWithBrowser() {
        val login = graph.spotifyBrowserLogin ?: return
        if (spotifyDirectBusy) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectError = null
            spotifyDirectProgress = ImportProgress("Waiting for Spotify sign-in")
            try {
                val session = login.signIn()
                if (session == null) {
                    spotifyDirectProgress = ImportProgress("Spotify sign-in cancelled")
                    return@launch
                }
                graph.spotify.authenticate(session)
                loadSpotifyPlaylistsNow()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "Spotify sign-in failed."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    fun signOutSpotify() {
        if (spotifyDirectBusy) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectProgress = ImportProgress("Signing out of Spotify")
            try {
                graph.spotify.logout()
            } finally {
                clearSpotifyAccountImport()
                spotifyDirectBusy = false
            }
        }
    }

    fun loadSpotifyPlaylists() {
        if (spotifyDirectBusy) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectError = null
            spotifyDirectProgress = ImportProgress("Loading Spotify playlists")
            try {
                loadSpotifyPlaylistsNow()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "Could not load Spotify playlists."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    fun toggleSpotifyPlaylist(uri: String) {
        spotifySelectedUris =
            if (uri in spotifySelectedUris) spotifySelectedUris - uri else spotifySelectedUris + uri
    }

    fun selectAllSpotifyPlaylists() {
        val all = spotifyAccountPlaylists.orEmpty().mapTo(linkedSetOf(), SpotifyPlaylistMeta::uri)
        spotifySelectedUris = if (spotifySelectedUris.size == all.size) emptySet() else all
    }

    fun reviewSpotifyPlaylists() {
        val selected = spotifyAccountPlaylists.orEmpty().filter { it.uri in spotifySelectedUris }
        if (selected.isEmpty() || spotifyDirectBusy) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectError = null
            spotifyDirectFailures = emptyList()
            spotifyDirectProgress = ImportProgress("Loading Spotify tracks")
            try {
                val loaded =
                    graph.spotify.loadPlaylistsForImport(
                        selected,
                        onProgress = { current, total ->
                            spotifyDirectProgress = ImportProgress("Loading Spotify playlists", current, total)
                        },
                        onTrackProgress = { _, _, current, total ->
                            spotifyDirectProgress = ImportProgress("Loading Spotify tracks", current, total)
                        },
                    )
                spotifyDirectFailures = loaded.failures.map { "${it.playlistName}: ${it.reason}" }
                val previews =
                    loaded.playlists.map { playlist ->
                        graph.imports.matchSpotifyPlaylist(
                            sourceId = playlist.uri,
                            name = playlist.name,
                            description = playlist.description,
                            coverUrl = playlist.image,
                            tracks = playlist.tracks,
                            market = market,
                            reachedTrackLimit = playlist.reachedTrackLimit,
                        ) { progress -> spotifyDirectProgress = progress }
                    }
                spotifyPreviews = previews
                spotifyPreviewIndex = 0
                spotifyPreviewName = previews.firstOrNull()?.name.orEmpty()
                spotifyPreviewDestination = null
                spotifyDirectProgress = ImportProgress("Ready to review")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "Could not load the selected Spotify playlists."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    /**
     * Edits the link field and remembers it. The draft is kept when the user
     * switches between signing in and importing by link, and across relaunches.
     */
    fun updateSpotifyLinkInput(text: String) {
        spotifyLinkInput = text
        // The previous link's read failure is no longer relevant once the text changes.
        spotifyDirectError = null
        spotifyLinkDraftJob?.cancel()
        spotifyLinkDraftJob = scope.launch {
            delay(400)
            runCatching { graph.settings.setSpotifyLinkDraft(text) }
        }
        lookupSpotifyLink(text)
    }

    /** Clears the link bar and its detected preview without starting a new session. */
    fun clearSpotifyLinkInput() {
        spotifyLinkDraftJob?.cancel()
        spotifyLinkLookupJob?.cancel()
        spotifyLinkInput = ""
        spotifyLinkInfo = null
        spotifyDirectError = null
        scope.launch { runCatching { graph.settings.setSpotifyLinkDraft("") } }
    }

    /** Reads the pasted playlist's name and size without importing any tracks. */
    private fun lookupSpotifyLink(text: String) {
        spotifyLinkLookupJob?.cancel()
        val trimmed = text.trim()
        if (!graph.spotifyLink.canHandle(trimmed)) {
            spotifyLinkInfo = null
            return
        }
        spotifyLinkLookupJob = scope.launch {
            delay(650)
            val info = runCatching { graph.spotifyLink.inspect(trimmed) }.getOrNull()
            if (spotifyLinkInput.trim() == trimmed) spotifyLinkInfo = info
        }
    }

    fun importSpotifyLink() {
        val input = spotifyLinkInput.trim()
        if (input.isBlank() || spotifyDirectBusy) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectError = null
            spotifyDirectSummary = null
            spotifyDirectFailures = emptyList()
            spotifyDirectProgress = ImportProgress("Reading Spotify link")
            try {
                val loaded =
                    graph.spotifyLink.loadPlaylist(input) { current, total ->
                        spotifyDirectProgress = ImportProgress("Reading Spotify tracks", current, total ?: 0)
                    }
                val preview =
                    graph.imports.matchSpotifyPlaylist(
                        sourceId = loaded.uri,
                        name = loaded.name,
                        description = loaded.description,
                        coverUrl = loaded.image,
                        tracks = loaded.tracks,
                        market = market,
                        reachedTrackLimit = loaded.reachedTrackLimit,
                    ) { progress -> spotifyDirectProgress = progress }
                spotifyPreviews = listOf(preview)
                spotifyPreviewIndex = 0
                spotifyPreviewName = preview.name
                spotifyPreviewDestination = null
                spotifyDirectProgress = ImportProgress("Ready to review")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "Could not read that Spotify link."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    fun selectSpotifyPreview(index: Int) {
        if (index !in spotifyPreviews.indices) return
        spotifyPreviewIndex = index
        spotifyPreviewName = spotifyPreviews[index].name
        spotifyPreviewDestination = null
    }

    fun toggleSpotifyPreviewTrack(trackIndex: Int) {
        val preview = spotifyPreviews.getOrNull(spotifyPreviewIndex) ?: return
        if (trackIndex !in preview.tracks.indices || preview.tracks[trackIndex].track == null) return
        val updated =
            preview.copy(
                tracks =
                    preview.tracks.mapIndexed { index, item ->
                        if (index == trackIndex) item.copy(selected = !item.selected) else item
                    },
            )
        spotifyPreviews = spotifyPreviews.mapIndexed { index, item ->
            if (index == spotifyPreviewIndex) updated else item
        }
    }

    fun setAllSpotifyPreviewTracks(selected: Boolean) {
        val preview = spotifyPreviews.getOrNull(spotifyPreviewIndex) ?: return
        val updated =
            preview.copy(
                tracks =
                    preview.tracks.map { item ->
                        if (item.track == null) item else item.copy(selected = selected)
                    },
            )
        spotifyPreviews = spotifyPreviews.mapIndexed { index, item ->
            if (index == spotifyPreviewIndex) updated else item
        }
    }

    /** Selects only the confidently matched tracks, leaving the rest untouched in place. */
    fun selectOnlyMatchedSpotifyTracks() {
        val preview = spotifyPreviews.getOrNull(spotifyPreviewIndex) ?: return
        val updated =
            preview.copy(
                tracks =
                    preview.tracks.map { item ->
                        if (item.track == null) item else item.copy(selected = item.status == MatchStatus.MATCHED)
                    },
            )
        spotifyPreviews = spotifyPreviews.mapIndexed { index, item ->
            if (index == spotifyPreviewIndex) updated else item
        }
    }

    /** Returns from the review step to the playlist chooser without losing the loaded playlists. */
    fun backFromSpotifyReview() {
        if (spotifyDirectBusy) return
        spotifyPreviews = emptyList()
        spotifyPreviewIndex = 0
        spotifyPreviewDestination = null
        spotifyPreviewName = ""
        spotifyDirectError = null
        spotifyDirectProgress = ImportProgress("Ready")
        spotifyDirectSummary = null
        spotifyDirectFailures = emptyList()
    }

    fun confirmSpotifyAccountImport() {
        if (spotifyPreviews.isEmpty() || spotifyDirectBusy) return
        if (spotifyPreviews.none { it.selectedCount > 0 }) return
        scope.launch {
            spotifyDirectBusy = true
            spotifyDirectError = null
            spotifyDirectProgress = ImportProgress("Adding tracks", 0, spotifyPreviews.sumOf { it.selectedCount })
            try {
                var imported = 0
                var lastSummary: ImportSummary? = null
                spotifyPreviews.forEachIndexed { index, preview ->
                    if (preview.selectedCount == 0) return@forEachIndexed
                    val single = spotifyPreviews.size == 1
                    val destination = if (single) spotifyPreviewDestination else null
                    val name = if (single) spotifyPreviewName.ifBlank { preview.name } else preview.name
                    val summary =
                        graph.imports.commitSpotifyPlaylist(
                            preview = preview,
                            destinationPlaylistId = destination,
                            newPlaylistName = name,
                        ) { progress ->
                            spotifyDirectProgress =
                                if (spotifyPreviews.size == 1) {
                                    progress
                                } else {
                                    ImportProgress(
                                        "${progress.stage} (${index + 1}/${spotifyPreviews.size})",
                                        progress.current,
                                        progress.total,
                                    )
                                }
                        }
                    imported += summary.tracksAdded
                    lastSummary = summary
                }
                spotifyDirectSummary =
                    lastSummary?.copy(
                        tracksAdded = imported,
                        playlistName = if (spotifyPreviews.size == 1) lastSummary?.playlistName else "Spotify playlists",
                    )
                // The summary replaces the review; keep the old previews from
                // rendering an import footer underneath it.
                spotifyPreviews = emptyList()
                spotifyPreviewIndex = 0
                refreshLibrary()
                loadHome()
                refreshImportHistory()
                spotifyDirectProgress = ImportProgress("Import complete")
                showToast("Imported $imported tracks from Spotify")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                spotifyDirectError = error.message ?: "The Spotify import failed."
            } finally {
                spotifyDirectBusy = false
            }
        }
    }

    /**
     * Leaves the signed-in playlist browser without signing out so the public
     * link form is reachable after a Spotify account has loaded its playlists.
     */
    fun showSpotifyPublicLinkImport() {
        spotifyAccountPlaylists = null
        spotifySelectedUris = emptySet()
        spotifyDirectError = null
        spotifyDirectProgress = ImportProgress("Ready")
    }

    /** Resets the import session; the pasted link draft is deliberately kept. */
    fun clearSpotifyAccountImport() {
        spotifyLinkEntry = false
        spotifyLinkLookupJob?.cancel()
        spotifyLinkInfo = null
        spotifyDirectError = null
        spotifyDirectProgress = ImportProgress("Ready")
        spotifyAccountPlaylists = null
        spotifySelectedUris = emptySet()
        spotifyPreviews = emptyList()
        spotifyPreviewIndex = 0
        spotifyPreviewDestination = null
        spotifyPreviewName = ""
        spotifyDirectSummary = null
        spotifyDirectFailures = emptyList()
    }

    private suspend fun loadSpotifyPlaylistsNow() {
        spotifyDirectProgress = ImportProgress("Loading Spotify playlists")
        val playlists = graph.spotify.loadPlaylists()
        spotifyAccountPlaylists = playlists
        spotifySelectedUris = emptySet()
        spotifyDirectProgress = ImportProgress("Ready to choose playlists")
    }

    fun leaveImportScreens() {
        spotifyDirectSummary = null
        if (route == Route.SpotifyAccount) goBack()
    }

    fun requestPlaylistDelete(playlist: Playlist) {
        playlistPendingDelete = playlist
    }

    fun cancelPlaylistDelete() {
        playlistPendingDelete = null
    }

    fun confirmDeletePlaylist() {
        val playlist = playlistPendingDelete ?: return
        playlistPendingDelete = null
        deletePlaylist(playlist.id)
    }

    fun deletePlaylist(playlistId: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.deletePlaylist(playlistId) } }
            playlists = playlists.filterNot { it.id == playlistId }
            prunePinnedPlaylists(playlists)
            if (route == Route.PlaylistRoute(playlistId)) goBack()
            showToast("Playlist deleted")
        }
    }

    fun renamePlaylist(playlistId: String, name: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.renamePlaylist(playlistId, name) } }
            playlists = playlists.map { if (it.id == playlistId) it.copy(name = name) else it }
            playlistDetail = playlistDetail?.let {
                if (it.playlist.id == playlistId) it.copy(playlist = it.playlist.copy(name = name)) else it
            }
            showToast("Playlist renamed")
        }
    }

    fun setPlaylistDescription(playlistId: String, description: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.setPlaylistDescription(playlistId, description) } }
            playlists = playlists.map { if (it.id == playlistId) it.copy(description = description) else it }
            playlistDetail = playlistDetail?.let {
                if (it.playlist.id == playlistId) it.copy(playlist = it.playlist.copy(description = description)) else it
            }
            showToast("Playlist details saved")
        }
    }

    fun setPlaylistCover(playlistId: String, coverUrl: String?) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.setPlaylistCover(playlistId, coverUrl) } }
            playlists = withContext(graph.io) {
                runCatching { graph.library.playlists() }.getOrDefault(playlists)
            }
            playlistDetail = playlistDetail?.let { detail ->
                if (detail.playlist.id != playlistId) return@let detail
                val updated = playlists.firstOrNull { it.id == playlistId }
                if (updated != null) detail.copy(playlist = updated) else detail
            }
            showToast(if (coverUrl == null) "Playlist cover reset" else "Playlist cover updated")
        }
    }

    fun addToPlaylist(playlistId: String, track: Track) {
        scope.launch {
            val added = withContext(graph.io) { runCatching { graph.library.addToPlaylist(playlistId, track) }.getOrDefault(false) }
            addToPlaylistTrack = null
            refreshLibrary()
            if (added) graph.analytics.trackTrackAddedToPlaylist()
            showToast(if (added) "Added to playlist" else "Could not add to that playlist")
        }
    }

    fun removeFromPlaylist(playlistId: String, entryId: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.library.removePlaylistEntry(playlistId, entryId) } }
            // The library row carries trackCount; keep it in step with the detail header.
            playlists = withContext(graph.io) {
                runCatching { graph.library.playlists() }.getOrDefault(playlists)
            }
            loadPlaylist(playlistId)
            showToast("Removed from playlist")
        }
    }

    /** Moves one playlist row while the Android edit mode is active. */
    fun movePlaylistEntry(playlistId: String, fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex || fromIndex < 0 || toIndex < 0) return
        scope.launch {
            withContext(graph.io) {
                runCatching { graph.library.movePlaylistTrack(playlistId, fromIndex, toIndex) }
            }
            loadPlaylist(playlistId, showLoading = false)
        }
    }

    // ------------------------------------------------------------------- detail

    /** Cached release cover for an album card, or null while it is unresolved. */
    fun albumArtwork(albumId: String): String? =
        albumArtworkCache[albumId]?.takeIf { it.isNotBlank() }

    /** Resolves a recent album's real cover once, falling back to its track art. */
    fun ensureAlbumArtwork(albumId: String) {
        if (albumId.isBlank() || albumId in albumArtworkCache || albumId in albumArtworkInFlight) return
        albumArtworkInFlight += albumId
        val currentMarket = graph.settings.settings.value.market
        scope.launch {
            val artwork = runCatching {
                withContext(graph.io) {
                    val detail = graph.catalog.album(albumId, currentMarket)
                    detail.album.artworkUrl?.takeIf { it.isNotBlank() }
                        ?: detail.tracks.firstNotNullOfOrNull { it.artworkUrl?.takeIf { it.isNotBlank() } }
                }
            }.getOrNull()
            albumArtworkCache[albumId] = artwork.orEmpty()
            albumArtworkInFlight -= albumId
        }
    }

    private fun loadAlbum(albumId: String) {
        albumDetail = null
        detailError = null
        detailLoading = true
        val currentMarket = graph.settings.settings.value.market
        scope.launch {
            runCatching { withContext(graph.io) { graph.catalog.album(albumId, currentMarket) } }
                .onSuccess { albumDetail = it; detailLoading = false }
                .onFailure {
                    detailError = it.message ?: "Could not load this album."
                    detailLoading = false
                }
        }
    }

    private fun loadArtist(artistId: String) {
        artistDetail = null
        detailError = null
        detailLoading = true
        val currentMarket = graph.settings.settings.value.market
        scope.launch {
            runCatching { withContext(graph.io) { graph.catalog.artist(artistId, currentMarket) } }
                .onSuccess { artistDetail = it; detailLoading = false }
                .onFailure {
                    detailError = it.message ?: "Could not load this artist."
                    detailLoading = false
                }
        }
    }

    private fun loadPlaylist(playlistId: String, showLoading: Boolean = true) {
        if (showLoading) detailLoading = true
        detailError = null
        scope.launch {
            runCatching {
                withContext(graph.io) {
                    val playlist = graph.library.playlists().firstOrNull { it.id == playlistId }
                    val entries = graph.library.playlistTrackEntries(playlistId)
                    if (playlist == null) null else PlaylistDetail(playlist, entries.map { it.track }, entries)
                }
            }.onSuccess {
                playlistDetail = it
                detailLoading = false
                if (it == null) detailError = "That playlist no longer exists."
            }.onFailure {
                detailError = it.message ?: "Could not load this playlist."
                detailLoading = false
            }
        }
    }

    fun reloadPlaylist() {
        val id = (route as? Route.PlaylistRoute)?.id ?: return
        loadPlaylist(id)
    }

    // ------------------------------------------------------- developer's choice

    fun refreshDeveloperChoice() {
        scope.launch { runCatching { graph.developerChoice.refresh(force = true) } }
    }

    fun openDeveloperChoice(id: String) = navigate(Route.DeveloperChoiceRoute(id))

    private fun loadDeveloperChoice(id: String) {
        detailLoading = true
        detailError = null
        scope.launch {
            val publications = runCatching { graph.developerChoice.refresh() }
                .getOrDefault(graph.developerChoice.published.value)
            val publication = publications.firstOrNull { it.id == id }
            developerChoiceDetail = publication
            detailLoading = false
            if (publication == null) {
                detailError = "This Developer's Choice playlist is no longer published."
            }
        }
    }

    /** Starts a published playlist through the existing queue and stream resolver. */
    fun playDeveloperChoice(id: String) {
        scope.launch {
            val publication = developerChoiceDetail?.takeIf { it.id == id }
                ?: runCatching { graph.developerChoice.refresh() }
                    .getOrDefault(graph.developerChoice.published.value)
                    .firstOrNull { it.id == id }
            if (publication == null) {
                showToast("That Developer's Choice playlist is no longer available")
                return@launch
            }
            val tracks = publication.tracks
            if (tracks.isEmpty()) {
                showToast("This playlist has no playable songs")
                return@launch
            }
            play(tracks.first(), tracks, publication.title, source = AnalyticsSources.DEVELOPER_CHOICE)
        }
    }

    fun playDeveloperChoice(publication: DeveloperChoicePlaylist, track: Track) {
        if (publication.tracks.isEmpty()) return
        play(track, publication.tracks, publication.title, source = AnalyticsSources.DEVELOPER_CHOICE)
    }

    // -------------------------------------------------------------- admin mode

    /** Live publication for a library playlist, used to label publish status. */
    fun developerChoicePublicationFor(playlistId: String): DeveloperChoicePlaylist? =
        adminPublications.firstOrNull { it.playlistId == playlistId && it.published }

    fun refreshDeveloperChoiceAdmin(force: Boolean = false) {
        if (!isAdmin) {
            adminPublications = emptyList()
            adminRecipients = emptyList()
            adminAndroidDevices = emptyList()
            adminNotificationHistory = emptyList()
            return
        }
        val user = (accountState.value as? AccountState.SignedIn)?.user ?: return
        val recentlyLoaded = adminRefreshedFor == user.id &&
            System.currentTimeMillis() - adminRefreshedAt < 20_000
        if (!force && recentlyLoaded) return
        if (!force && adminRefreshJob?.isActive == true) return
        adminRefreshJob?.cancel()
        adminRefreshJob = scope.launch {
            adminBusy = true
            adminError = null
            try {
                reloadAdmin(graph.auth.validSession())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminBusy = false
            }
        }
    }

    fun publishPlaylistToDeveloperChoice(
        playlist: Playlist,
        title: String,
        description: String,
        artworkUrl: String?,
    ) {
        if (!isAdmin) {
            showToast("Administrator access required")
            return
        }
        scope.launch {
            adminPublishBusy = true
            adminError = null
            adminNotice = null
            try {
                val session = graph.auth.validSession()
                val entries = withContext(graph.io) { graph.library.playlistTrackEntries(playlist.id) }
                // Only public https covers travel to other devices; a local file
                // path stays on this device and the server falls back to track art.
                val publicArtwork = artworkUrl?.trim()?.takeIf {
                    it.startsWith("https://") || it.startsWith("http://")
                }
                val result = graph.developerChoice.publish(
                    session = session,
                    playlist = playlist,
                    entries = entries,
                    title = title.ifBlank { playlist.name },
                    description = description,
                    artworkUrl = publicArtwork,
                )
                reloadAdmin(session)
                val skipped = (playlist.trackCount - result.publishedTracks).coerceAtLeast(0)
                adminNotice = buildString {
                    append("Published \"${title.ifBlank { playlist.name }}\" to Developer's Choice")
                    append(" · ${result.publishedTracks} playable")
                    if (skipped > 0) append(", $skipped skipped")
                }
                showToast(adminNotice.orEmpty())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
                showToast(adminError.orEmpty())
            } finally {
                adminPublishBusy = false
            }
        }
    }

    fun updateDeveloperChoicePublication(
        publication: DeveloperChoicePlaylist,
        title: String,
        description: String,
        artworkUrl: String?,
    ) {
        if (!isAdmin) return
        scope.launch {
            adminPublishBusy = true
            adminError = null
            try {
                val session = graph.auth.validSession()
                val publicArtwork = artworkUrl?.trim()?.takeIf {
                    it.startsWith("https://") || it.startsWith("http://")
                }
                graph.developerChoice.update(
                    session,
                    publication,
                    title.ifBlank { publication.title },
                    description,
                    publicArtwork,
                )
                reloadAdmin(session)
                adminNotice = "Developer's Choice details saved"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminPublishBusy = false
            }
        }
    }

    fun setDeveloperChoicePublished(publication: DeveloperChoicePlaylist, published: Boolean) {
        if (!isAdmin) return
        scope.launch {
            adminPublishBusy = true
            adminError = null
            try {
                val session = graph.auth.validSession()
                graph.developerChoice.setPublished(session, publication, published)
                reloadAdmin(session)
                adminNotice = if (published) {
                    "\"${publication.title}\" is live on Developer's Choice"
                } else {
                    "\"${publication.title}\" was unpublished. Your library playlist is unchanged."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminPublishBusy = false
            }
        }
    }

    fun moveDeveloperChoicePublication(publication: DeveloperChoicePlaylist, delta: Int) {
        if (!isAdmin) return
        scope.launch {
            adminPublishBusy = true
            adminError = null
            try {
                val session = graph.auth.validSession()
                graph.developerChoice.move(session, adminPublications, publication.id, delta)
                reloadAdmin(session)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminPublishBusy = false
            }
        }
    }

    fun deleteDeveloperChoicePublication(publication: DeveloperChoicePlaylist) {
        if (!isAdmin) return
        scope.launch {
            adminPublishBusy = true
            adminError = null
            try {
                val session = graph.auth.validSession()
                graph.developerChoice.remove(session, publication)
                reloadAdmin(session)
                adminNotice = "\"${publication.title}\" was removed from Developer's Choice"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminPublishBusy = false
            }
        }
    }

    fun updateAdminNotificationTitle(value: String) {
        adminNotificationTitle = value
        adminError = null
    }

    fun updateAdminNotificationBody(value: String) {
        adminNotificationBody = value
        adminError = null
    }

    fun updateAdminNotificationRoute(value: String) {
        adminNotificationRoute = value
    }

    fun selectAdminAudience(value: String) {
        if (value != "all" && value != "selected") return
        adminAudience = value
        if (value == "all") adminSelectedRecipients = emptySet()
    }

    fun toggleAdminRecipient(targetKey: String) {
        adminSelectedRecipients = if (targetKey in adminSelectedRecipients) {
            adminSelectedRecipients - targetKey
        } else {
            adminSelectedRecipients + targetKey
        }
    }

    fun sendAdminNotification() {
        if (!isAdmin || adminNotificationBusy) return
        val title = adminNotificationTitle.trim()
        val message = adminNotificationBody.trim()
        if (title.isEmpty() || message.isEmpty()) {
            adminError = "Add a notification title and message."
            return
        }
        val selectedTargets = adminRecipients.filter {
            it.targetKey in adminSelectedRecipients && it.canReceive
        }
        if (adminAudience == "selected" && selectedTargets.isEmpty()) {
            adminError = "Select at least one eligible account or guest device."
            return
        }
        scope.launch {
            adminNotificationBusy = true
            adminError = null
            adminNotice = null
            try {
                val session = graph.auth.validSession()
                val summary = graph.developerChoice.sendNotification(
                    session = session,
                    title = title,
                    message = message,
                    route = adminNotificationRoute,
                    audience = adminAudience,
                    targetUserIds = selectedTargets
                        .filterNot { it.isGuest }
                        .mapNotNull { it.userId },
                    targetDeviceIds = selectedTargets
                        .filter { it.isGuest }
                        .map { it.deviceId }
                        .filter { it.isNotBlank() },
                )
                adminNotificationHistory = runCatching {
                    graph.developerChoice.notificationHistory(session)
                }.getOrDefault(adminNotificationHistory)
                adminNotice = when {
                    summary.recipients == 0 -> summary.message ?: "No registered Android devices yet."
                    summary.failed > 0 -> "Sent to ${summary.sent} of ${summary.recipients} Android devices · ${summary.failed} failed"
                    else -> "Sent to ${summary.sent} Android ${if (summary.sent == 1) "device" else "devices"}"
                }
                if (summary.failed > 0) {
                    adminError = "Delivery failed for ${summary.failed} " +
                        "${if (summary.failed == 1) "device" else "devices"}. " +
                        "Delivery history shows the Firebase error."
                }
                adminNotificationTitle = ""
                adminNotificationBody = ""
                adminNotificationRoute = ""
                showToast(adminNotice.orEmpty())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminNotificationBusy = false
            }
        }
    }

    fun clearAdminMessages() {
        adminError = null
        adminNotice = null
    }

    /** Deletes the admin-visible delivery history. The server cascades details. */
    fun clearAdminNotificationHistory() {
        if (!isAdmin || adminHistoryClearBusy) return
        scope.launch {
            adminHistoryClearBusy = true
            adminError = null
            adminNotice = null
            try {
                val session = graph.auth.validSession()
                graph.developerChoice.clearNotificationHistory(session)
                adminNotificationHistory = emptyList()
                adminNotice = "Delivery history deleted"
                showToast(adminNotice.orEmpty())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adminError = adminMessage(error)
            } finally {
                adminHistoryClearBusy = false
            }
        }
    }

    /**
     * A reinstall or cleared database gets a new install id. Keep only the newest
     * report per device, and hide devices that have stopped reporting for a month.
     */
    private fun currentAndroidDevices(devices: List<AndroidDevice>): List<AndroidDevice> {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        return devices
            .mapNotNull { device ->
                val seenAt = device.lastSeenAt?.let(::isoToMillis) ?: return@mapNotNull null
                if (seenAt < cutoff) null else device to seenAt
            }
            .groupBy { (device, _) -> device.deviceName.ifBlank { device.deviceId } }
            .map { (_, reports) -> reports.maxByOrNull { (_, seenAt) -> seenAt }!! }
            .sortedByDescending { (_, seenAt) -> seenAt }
            .map { (device, _) -> device }
    }

    private suspend fun reloadAdmin(session: StoredSession) {
        adminPublications = graph.developerChoice.loadForAdmin(session)
        adminRecipients = runCatching { graph.developerChoice.recipients(session) }
            .getOrDefault(adminRecipients)
        adminAndroidDevices = runCatching { graph.developerChoice.androidDevices(session) }
            .getOrDefault(adminAndroidDevices)
            .let(::currentAndroidDevices)
        adminNotificationHistory = runCatching { graph.developerChoice.notificationHistory(session) }
            .getOrDefault(adminNotificationHistory)
        adminRefreshedFor = session.user.id
        adminRefreshedAt = System.currentTimeMillis()
    }

    private fun adminMessage(error: Exception): String = when (error) {
        is DeveloperChoiceException -> error.message ?: "Admin request failed."
        is AuthException -> error.message ?: "Sign in again to use Admin Mode."
        else -> error.message ?: "Admin request failed."
    }

    // ----------------------------------------------------- android push tokens

    /** Called by the Android FCM service on registration and token refresh. */
    fun onFcmToken(token: String) {
        if (token.isBlank()) return
        scope.launch {
            fcmToken = token
            registerPendingFcmToken()
        }
    }

    private fun registerPendingFcmToken() {
        val token = fcmToken ?: return
        val state = accountState.value
        if (state is AccountState.Restoring) return
        val user = (state as? AccountState.SignedIn)?.user
        val key = "${user?.id ?: "guest"}:$token"
        if (key == registeredFcmKey) return
        if (fcmRegistrationJob?.isActive == true) fcmRegistrationJob?.cancel()
        fcmRegistrationJob = scope.launch {
            runCatching {
                val deviceId = graph.sync.deviceId()
                if (user != null) {
                    val session = graph.auth.validSession()
                    graph.developerChoice.registerDeviceToken(
                        session,
                        deviceId,
                        token,
                        appVersion,
                        platformName,
                    )
                } else {
                    graph.developerChoice.registerGuestDeviceToken(
                        deviceId,
                        token,
                        appVersion,
                        platformName,
                    )
                }
                registeredFcmKey = key
            }
        }
    }

    /**
     * Reports this Android install's app version even before anyone signs in, so
     * Admin Mode can see guest devices too. Runs once per auth state change.
     */
    private fun reportAndroidInstall(signedIn: Boolean) {
        if (!platformName.startsWith("Android")) return
        if (lastReportedAndroidInstall == signedIn) return
        lastReportedAndroidInstall = signedIn
        scope.launch {
            val session = runCatching { graph.auth.validSession() }.getOrNull()
            runCatching {
                graph.developerChoice.registerAndroidInstall(
                    deviceId = graph.sync.deviceId(),
                    deviceName = platformName,
                    appVersion = appVersion,
                    signedIn = signedIn,
                    accessToken = session?.accessToken,
                )
            }
        }
    }

    /** Opens the screen named by a notification's `revibe_route` payload. */
    fun openNotificationDestination(route: String?) {
        val target = route?.trim().orEmpty()
        when {
            target.startsWith("developer_choice:") -> {
                val id = target.substringAfter("developer_choice:")
                if (id.isNotBlank()) openDeveloperChoice(id) else openHome()
            }
            target == "library" -> navigate(Route.Library)
            target == "search" -> openSearch()
            target == "account" -> openAccount()
            else -> openHome()
        }
    }

    // --------------------------------------------------------------------- play

    fun play(
        track: Track,
        context: List<Track> = listOf(track),
        contextName: String = "ReVibe",
        playlistId: String? = null,
        albumId: String? = null,
        source: String? = null,
    ) {
        val list = context.ifEmpty { listOf(track) }
        val index = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        if (playlistId != null) recordPlaylistPlay(playlistId)
        playingPlaylistId = playlistId
        playingAlbumId = albumId
        graph.player.playQueue(
            tracks = list,
            startIndex = index,
            contextName = contextName,
            contextSource = playbackSourceFor(contextName, playlistId, albumId, source),
        )
    }

    private fun playbackSourceFor(
        contextName: String,
        playlistId: String?,
        albumId: String?,
        explicit: String?,
    ): String = explicit ?: when {
        playlistId != null -> AnalyticsSources.PLAYLIST
        albumId != null -> AnalyticsSources.ALBUM
        contextName.equals("Search", ignoreCase = true) -> AnalyticsSources.SEARCH
        contextName.equals("Liked Songs", ignoreCase = true) -> AnalyticsSources.LIKED_SONGS
        contextName.equals("Local files", ignoreCase = true) -> AnalyticsSources.LOCAL_FILES
        contextName.equals("Home", ignoreCase = true) -> AnalyticsSources.HOME
        contextName.equals("Recently played", ignoreCase = true) -> AnalyticsSources.RECENTLY_PLAYED
        else -> AnalyticsSources.OTHER
    }

    /**
     * Starts a recent song with the current Search results as its Up next queue,
     * matching the source label and context used by a Search result row.
     */
    fun playRecentFromSearch(track: Track) {
        val top = searchResults?.tracks.orEmpty().take(4)
        val context = if (top.any { it.id == track.id }) {
            top
        } else {
            listOf(track) + top
        }
        play(track, context, "Search")
    }

    fun playAlbum(detail: AlbumDetail, shuffled: Boolean = false) {
        if (detail.tracks.isEmpty()) return
        if (shuffled && !playerState.value.shuffle) graph.player.toggleShuffle()
        if (!shuffled && playerState.value.shuffle) graph.player.toggleShuffle()
        playingPlaylistId = null
        playingAlbumId = detail.album.id
        graph.player.playQueue(detail.tracks, 0, detail.album.title, AnalyticsSources.ALBUM)
    }

    /** Resolves an album before playing so card play buttons start audio, not a page open. */
    fun playAlbumById(albumId: String) {
        scope.launch {
            val currentMarket = graph.settings.settings.value.market
            val detail = withContext(graph.io) {
                runCatching { graph.catalog.album(albumId, currentMarket) }.getOrNull()
            } ?: return@launch
            if (detail.tracks.isEmpty()) return@launch
            if (playerState.value.shuffle) graph.player.toggleShuffle()
            playingPlaylistId = null
            playingAlbumId = detail.album.id
            graph.player.playQueue(detail.tracks, 0, detail.album.title, AnalyticsSources.ALBUM)
        }
    }

    fun playLiked(shuffled: Boolean = false) {
        if (likedTracks.isEmpty()) return
        if (shuffled && !playerState.value.shuffle) graph.player.toggleShuffle()
        if (!shuffled && playerState.value.shuffle) graph.player.toggleShuffle()
        playingPlaylistId = null
        playingAlbumId = null
        graph.player.playQueue(likedTracks, 0, "Liked Songs", AnalyticsSources.LIKED_SONGS)
    }

    /** Starts a recent playlist from a home-card play button without leaving home. */
    fun playPlaylistById(playlistId: String) {
        scope.launch {
            val detail = withContext(graph.io) {
                runCatching {
                    val playlist = graph.library.playlists().firstOrNull { it.id == playlistId }
                    val entries = graph.library.playlistTrackEntries(playlistId)
                    if (playlist == null) null else PlaylistDetail(playlist, entries.map { it.track }, entries)
                }.getOrNull()
            }
            if (detail == null || detail.tracks.isEmpty()) {
                showToast("This playlist has no songs to play")
                return@launch
            }
            playPlaylist(detail)
        }
    }

    fun playPlaylist(detail: PlaylistDetail, shuffled: Boolean = false) {
        if (detail.tracks.isEmpty()) return
        if (shuffled && !playerState.value.shuffle) graph.player.toggleShuffle()
        if (!shuffled && playerState.value.shuffle) graph.player.toggleShuffle()
        recordPlaylistPlay(detail.playlist.id)
        playingPlaylistId = detail.playlist.id
        playingAlbumId = null
        graph.player.playQueue(detail.tracks, 0, detail.playlist.name, AnalyticsSources.PLAYLIST)
    }

    private fun recordPlaylistPlay(playlistId: String) {
        scope.launch {
            withContext(graph.io) {
                runCatching { graph.library.recordPlaylistPlay(playlistId) }
            }
            val latest = withContext(graph.io) {
                runCatching { graph.library.recentlyPlayedPlaylists(8) }.getOrNull()
            }
            if (latest != null) recentlyPlayedPlaylists = latest
        }
    }

    fun playArtistTop(tracks: List<Track>, artistName: String, shuffled: Boolean = false) {
        if (tracks.isEmpty()) return
        if (shuffled && !playerState.value.shuffle) graph.player.toggleShuffle()
        if (!shuffled && playerState.value.shuffle) graph.player.toggleShuffle()
        playingPlaylistId = null
        playingAlbumId = null
        graph.player.playQueue(tracks, 0, artistName, AnalyticsSources.ARTIST)
    }

    fun addToQueue(track: Track) {
        graph.player.addToQueue(track)
        showToast("Added to queue")
    }

    fun playNext(track: Track) {
        graph.player.playNext(track)
        showToast("Playing next")
    }

    fun testYouTube() {
        scope.launch {
            val reachable = withContext(graph.io) {
                runCatching { graph.youtube.searchTracks("arijit singh", market, 1).isNotEmpty() }.getOrDefault(false)
            }
            showToast(
                if (reachable) "The catalog is reachable"
                else "Catalog: ${graph.youtube.diagnostic.value}",
            )
        }
    }

    /** Mirrors the controller's persisted autoplay choice for the queue panel. */
    val autoplayEnabled: Boolean
        get() = playerState.value.autoplayEnabled

    fun toggleAutoplay() {
        val enabled = !graph.player.state.value.autoplayEnabled
        graph.player.setAutoplayEnabled(enabled)
        scope.launch { graph.settings.setAutoplayEnabled(enabled) }
        showToast(if (enabled) "Autoplay on" else "Autoplay off")
    }

    fun clearQueue() {
        graph.player.clearQueue()
        showToast("Queue cleared")
    }

    fun moveQueueItem(from: Int, to: Int) = graph.player.moveInQueue(from, to)

    fun refreshHistory() {
        scope.launch {
            val history = withContext(graph.io) {
                runCatching { graph.library.recentHistory(40) }.getOrDefault(emptyList())
            }
            recentHistory = history
            recentTracks = history.map { it.track }
        }
    }

    /** Saves the real live queue, preserving order, as a normal SQLite playlist. */
    fun saveQueueAsPlaylist() {
        val tracks = playerState.value.queue.distinctBy { it.id }
        if (tracks.isEmpty()) {
            showToast("The queue is empty")
            return
        }
        scope.launch {
            val playlist = withContext(graph.io) {
                runCatching { graph.library.createPlaylist("Saved queue") }.getOrNull()
            }
            if (playlist == null) {
                showToast("Could not save the queue")
                return@launch
            }
            tracks.forEach { track ->
                withContext(graph.io) { runCatching { graph.library.addToPlaylist(playlist.id, track) } }
            }
            refreshLibrary()
            graph.analytics.trackPlaylistCreated(AnalyticsSources.SAVED_QUEUE, tracks.size)
            showToast("Saved ${tracks.size} tracks to \"${playlist.name}\"")
        }
    }

    fun toggleShuffle() = graph.player.toggleShuffle()
    fun cycleRepeat() = graph.player.cycleRepeat()
    fun togglePlayPause() = graph.player.togglePlayPause()
    fun nextTrack() = graph.player.next()
    fun previousTrack() = graph.player.previous()
    fun cycleRepeatMode() = graph.player.cycleRepeat()
    fun playQueueAt(index: Int) = graph.player.playAt(index)
    fun removeQueueAt(index: Int) = graph.player.removeFromQueue(index)
    fun seekToFraction(fraction: Float) {
        val duration = playerState.value.durationMs
        if (duration > 0) graph.player.seekTo((duration * fraction).toLong())
    }

    fun setVolume(volume: Float) {
        graph.player.setVolume(volume)
        volumePersistJob?.cancel()
        volumePersistJob = scope.launch {
            delay(500)
            graph.settings.setVolume(volume)
        }
    }

    // ------------------------------------------------------------ session restore

    /**
     * Saves what is loaded about every ten seconds of playback and immediately on
     * track, pause, seek-bucket or queue-mode changes. The desktop close path calls
     * [persistPlaybackSession] for the exact final position.
     */
    private fun startPlaybackSessionPersistence() {
        scope.launch {
            graph.player.state.collect { state ->
                val track = state.current
                if (track == null) {
                    if (lastSessionSignature != null) {
                        lastSessionSignature = null
                        lastSessionBucket = -1L
                        withContext(graph.io) { runCatching { graph.playbackSession.clear() } }
                    }
                    return@collect
                }
                val signature = buildString {
                    append(track.id).append('|')
                    append(state.index).append('|')
                    append(state.entries.map { it.track.id }.hashCode()).append('|')
                    append(state.shuffle).append('|')
                    append(state.repeat).append('|')
                    append(state.contextName).append('|')
                    append(state.isPlaying)
                }
                val bucket = state.positionMs / SESSION_SAVE_BUCKET_MS
                // A load in flight reports a transient 0 before the restore seek lands;
                // keep the already-saved position for that row until it is ready.
                if (state.isBuffering && signature == lastSessionSignature) return@collect
                if (signature == lastSessionSignature && bucket == lastSessionBucket) return@collect
                lastSessionSignature = signature
                lastSessionBucket = bucket
                val snapshot = state.toPlaybackSession()
                withContext(graph.io) { runCatching { graph.playbackSession.save(snapshot) } }
            }
        }
    }

    /** Blocking-safe snapshot write used right before the window closes. */
    suspend fun persistPlaybackSession() {
        val state = graph.player.state.value
        withContext(graph.io) {
            runCatching {
                if (state.current == null) {
                    graph.playbackSession.clear()
                } else {
                    graph.playbackSession.save(state.toPlaybackSession())
                }
            }
        }
    }

    private fun com.revibe.playback.PlayerState.toPlaybackSession() = PlaybackSession(
        queue = queue,
        index = index.coerceAtLeast(0),
        positionMs = positionMs.coerceAtLeast(0),
        shuffle = shuffle,
        repeat = repeat,
        contextName = contextName,
    )

    private companion object {
        const val SESSION_SAVE_BUCKET_MS = 10_000L
    }

    // ---------------------------------------------------------------------- local

    fun refreshLocal() {
        scope.launch {
            withContext(graph.io) {
                runCatching {
                    graph.local.tracks() to graph.local.folders()
                }
            }.onSuccess { (tracks, folders) ->
                localTracks = tracks
                scanFolders = folders
            }
        }
    }

    fun addLocalFolder() {
        scope.launch {
            val folder = withContext(Dispatchers.Main) { runCatching { graph.folderPicker.pickFolder() }.getOrNull() }
                ?: return@launch
            withContext(graph.io) { runCatching { graph.local.addFolder(folder) } }
            refreshLocal()
            showToast("Folder added")
        }
    }

    fun removeLocalFolder(folder: String) {
        scope.launch {
            withContext(graph.io) { runCatching { graph.local.removeFolder(folder) } }
            refreshLocal()
        }
    }

    fun scanLocal() {
        if (scanning) return
        scanning = true
        scanReport = null
        scope.launch {
            val report = withContext(graph.io) {
                runCatching {
                    graph.local.scan { scanned, total -> scanProgress = scanned to total }
                }.getOrElse { ScanReport(errors = listOf(it.message ?: "Scan failed")) }
            }
            scanReport = report
            scanning = false
            refreshLocal()
            showToast(
                when {
                    report.errors.isNotEmpty() && report.added == 0 -> "Scan finished with errors"
                    else -> "Library updated: ${report.added} added, ${report.updated} refreshed"
                },
            )
        }
    }

    fun removeLocalTrack(track: Track) {
        showToast("Delete files from disk is not enabled in this build")
    }

    // ------------------------------------------------------------------- settings

    fun changeMarket(newMarket: String) {
        scope.launch {
            graph.settings.setMarket(newMarket)
            market = graph.settings.settings.value.market
            loadHome()
            if (searchQuery.length >= 2) performSearch(searchQuery)
        }
    }

    fun toggleRightPanel() {
        rightPanelVisible = !rightPanelVisible
        if (!rightPanelVisible) clearAddToPlaylist()
        scope.launch { graph.settings.setRightPanel(rightPanelVisible) }
    }

    fun toggleMiniplayer() {
        miniplayer = !miniplayer
    }

    fun exitMiniplayer() {
        miniplayer = false
    }

    fun closeRightPanel() {
        clearAddToPlaylist()
        if (!rightPanelVisible) return
        rightPanelVisible = false
        scope.launch { graph.settings.setRightPanel(false) }
    }

    /** Opens Spotify-style song search in the right rail for this playlist. */
    fun openAddToPlaylist(playlistId: String) {
        addToPlaylistPlaylistId = playlistId
        addToPlaylistQuery = ""
        addToPlaylistResults = emptyList()
        addToPlaylistAddedIds = emptySet()
        addToPlaylistError = null
        addToPlaylistLoading = true
        rightPanelVisible = true
        scope.launch { graph.settings.setRightPanel(true) }
        loadAddToPlaylistSuggestions(playlistId)
    }

    private fun loadAddToPlaylistSuggestions(playlistId: String) {
        addToPlaylistJob?.cancel()
        addToPlaylistLoading = true
        addToPlaylistJob = scope.launch {
            val existing = withContext(graph.io) {
                runCatching { graph.library.playlistTrackEntries(playlistId).map { it.track.id }.toSet() }
                    .getOrDefault(emptySet())
            }
            if (addToPlaylistPlaylistId != playlistId || addToPlaylistQuery.isNotEmpty()) return@launch
            addToPlaylistAddedIds = existing
            val discovered = (shelves + personalShelves).flatMap { shelf ->
                shelf.items.mapNotNull { it.track }
            }
            addToPlaylistSuggestions = (likedTracks + recentTracks + discovered)
                .filter { it.id !in existing }
                .distinctBy { it.id }
                .take(24)
            addToPlaylistLoading = false
        }
    }

    fun onAddToPlaylistQueryChange(query: String) {
        addToPlaylistQuery = query
        addToPlaylistJob?.cancel()
        addToPlaylistError = null
        if (query.trim().length < 2) {
            addToPlaylistResults = emptyList()
            addToPlaylistLoading = false
            val playlistId = addToPlaylistPlaylistId
            if (query.isBlank() && playlistId != null && addToPlaylistSuggestions.isEmpty()) {
                loadAddToPlaylistSuggestions(playlistId)
            }
            return
        }
        addToPlaylistLoading = true
        addToPlaylistJob = scope.launch {
            delay(280)
            try {
                val results = withContext(graph.io) {
                    graph.catalog.search(query.trim(), market)
                }
                if (addToPlaylistQuery == query && addToPlaylistPlaylistId != null) {
                    addToPlaylistResults = results.tracks
                    addToPlaylistLoading = false
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (addToPlaylistQuery == query) {
                    addToPlaylistError = error.message ?: "Search failed."
                    addToPlaylistLoading = false
                }
            }
        }
    }

    fun clearAddToPlaylistQuery() {
        if (addToPlaylistQuery.isNotEmpty()) onAddToPlaylistQueryChange("")
    }

    fun addTrackToOpenPlaylist(track: Track) {
        val playlistId = addToPlaylistPlaylistId ?: return
        if (track.id in addToPlaylistAddedIds) return
        addToPlaylistAddedIds = addToPlaylistAddedIds + track.id
        scope.launch {
            val added = withContext(graph.io) {
                runCatching { graph.library.addToPlaylist(playlistId, track) }.getOrDefault(false)
            }
            if (added) {
                refreshLibrary()
                loadPlaylist(playlistId, showLoading = false)
                val name = playlists.firstOrNull { it.id == playlistId }?.name
                showToast(name?.let { "Added to $it" } ?: "Added to playlist")
            } else {
                addToPlaylistAddedIds = addToPlaylistAddedIds - track.id
                showToast("Could not add to that playlist")
            }
        }
    }

    /** Closes the playlist song picker without changing the desktop right-rail preference. */
    fun closeAddToPlaylist() = clearAddToPlaylist()

    private fun clearAddToPlaylist() {
        addToPlaylistJob?.cancel()
        addToPlaylistPlaylistId = null
        addToPlaylistQuery = ""
        addToPlaylistResults = emptyList()
        addToPlaylistSuggestions = emptyList()
        addToPlaylistAddedIds = emptySet()
        addToPlaylistLoading = false
        addToPlaylistError = null
    }

    fun toggleCompactSidebar() {
        compactSidebar = !compactSidebar
        scope.launch { graph.settings.setCompactSidebar(compactSidebar) }
    }

    /** Drops pins whose playlists no longer exist (removed here or by another device). */
    private fun prunePinnedPlaylists(playlists: List<Playlist>) {
        val existing = playlists.mapTo(mutableSetOf()) { it.id }
        val pruned = pinnedPlaylistIds.intersect(existing)
        if (pruned != pinnedPlaylistIds) {
            pinnedPlaylistIds = pruned
            scope.launch { graph.settings.setPinnedPlaylistIds(pruned) }
        }
    }

    fun togglePlaylistPin(playlistId: String) {
        val updated = if (playlistId in pinnedPlaylistIds) {
            pinnedPlaylistIds - playlistId
        } else {
            pinnedPlaylistIds + playlistId
        }
        pinnedPlaylistIds = updated
        scope.launch { graph.settings.setPinnedPlaylistIds(updated) }
    }

    fun resizeLeftPanel(width: Float) {
        leftPanelWidth = LayoutSpec.clampLeft(width)
        scheduleLayoutPersist()
    }

    fun resizeRightPanel(width: Float) {
        rightPanelWidth = LayoutSpec.clampRight(width)
        scheduleLayoutPersist()
    }

    fun resetLeftPanelWidth() = resizeLeftPanel(LayoutSpec.LEFT_DEFAULT)

    fun resetRightPanelWidth() = resizeRightPanel(LayoutSpec.RIGHT_DEFAULT)

    private fun scheduleLayoutPersist() {
        layoutPersistJob?.cancel()
        layoutPersistJob = scope.launch {
            delay(240)
            graph.settings.setPanelWidths(leftPanelWidth, rightPanelWidth)
        }
    }

    fun selectRightTab(tab: RightTab) {
        clearAddToPlaylist()
        rightTab = tab
        if (!rightPanelVisible) {
            rightPanelVisible = true
            scope.launch { graph.settings.setRightPanel(true) }
        }
    }

    /**
     * Opens the lyrics/queue rail. Pressing the same tab again returns the rail
     * to Now playing without hiding the whole panel.
     */
    fun toggleRightTab(tab: RightTab) {
        if (rightPanelVisible && rightTab == tab) {
            selectRightTab(RightTab.NOW_PLAYING)
        } else {
            selectRightTab(tab)
        }
    }

    fun showToast(message: String) {
        toast = message
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(2600)
            if (toast == message) toast = null
        }
    }

    fun dismissToast() {
        toast = null
    }

    fun clearPlayerError() = graph.player.clearError()

    // ------------------------------------------------------------------- account

    fun clearAccountMessages() {
        authError = null
        accountNotice = null
        accountSwitchRequired = false
    }

    /** Surfaces a deep-link failure (expired or malformed recovery link). */
    fun showAccountError(message: String) {
        authError = message
        showToast(message)
    }

    fun signIn(email: String, password: String) {
        if (authBusy) return
        scope.launch {
            authBusy = true
            authError = null
            accountNotice = null
            try {
                graph.auth.signIn(email, password)
                linkLocalLibrary()
                accountNotice = "Signed in. Your account library will sync in the background."
                refreshLibrary()
                loadHome()
                refreshDeveloperChoiceAdmin(force = true)
                registerPendingFcmToken()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                authError = accountError(error)
            } finally {
                authBusy = false
            }
        }
    }

    fun signInWithGoogle() {
        if (authBusy) return
        scope.launch {
            authBusy = true
            authError = null
            accountNotice = null
            try {
                graph.auth.signInWithGoogle()
                linkLocalLibrary()
                accountNotice = "Signed in with Google. Your account library will sync in the background."
                refreshLibrary()
                loadHome()
                refreshDeveloperChoiceAdmin(force = true)
                registerPendingFcmToken()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                authError = accountError(error)
            } finally {
                authBusy = false
            }
        }
    }

    fun signUp(email: String, password: String) {
        if (authBusy) return
        scope.launch {
            authBusy = true
            authError = null
            accountNotice = null
            try {
                graph.auth.signUp(email, password)
                if (graph.auth.state.value is AccountState.SignedIn) linkLocalLibrary()
                if (graph.auth.state.value is AccountState.AwaitingConfirmation) {
                    accountNotice = "Check your email to confirm the account, then sign in."
                } else {
                    accountNotice = "Account created. Your local library is being linked to it."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                authError = accountError(error)
            } finally {
                authBusy = false
            }
        }
    }

    /** Refuses to merge this device's library into a different account. */
    private suspend fun linkLocalLibrary() {
        if (!graph.sync.claimLocalLibrary()) {
            runCatching { graph.auth.signOut() }
            // Even if the remote revoke fails, the rejected account must not stay
            // signed in and see the previous account's local library.
            graph.auth.clearLocalSession()
            accountSwitchRequired = true
            throw IllegalStateException(
                "This device's local library is linked to a different account. Switch accounts to remove it from this device, or sign in with the account that owns it.",
            )
        }
        accountSwitchRequired = false
    }

    fun signOut() {
        if (authBusy) return
        scope.launch {
            authBusy = true
            authError = null
            accountNotice = null
            accountSwitchRequired = false
            runCatching { graph.auth.signOut() }
                .onFailure { authError = accountError(it) }
                .onSuccess { accountNotice = "Signed out. Your local library remains on this device." }
            adminPublications = emptyList()
            adminRecipients = emptyList()
            adminAndroidDevices = emptyList()
            adminNotificationHistory = emptyList()
            adminRefreshedFor = null
            registeredFcmKey = null
            authBusy = false
        }
    }

    fun requestPasswordReset(email: String) {
        if (authBusy) return
        scope.launch {
            authBusy = true
            authError = null
            accountNotice = null
            runCatching { graph.auth.requestPasswordReset(email) }
                .onSuccess {
                    accountNotice = "Password reset email sent. Open the link on this device to choose a new password."
                    if (graph.auth.supportsInAppRecovery) waitForRecoveryLink()
                }
                .onFailure { authError = accountError(it) }
            authBusy = false
        }
    }

    /** Desktop finishes the recovery on its loopback listener while the app is open. */
    private fun waitForRecoveryLink() {
        passwordRecoveryJob?.cancel()
        passwordRecoveryJob = scope.launch {
            runCatching { graph.auth.awaitRecoveryCode() }
                .onSuccess { arrived ->
                    if (arrived) {
                        passwordResetReady = true
                        accountNotice = "Choose a new password for your account."
                    }
                }
                .onFailure { authError = accountError(it) }
        }
    }

    /** Android: called by MainActivity when `revibe://auth-callback?flow=recovery` arrives. */
    fun completePasswordReset(code: String) {
        if (code.isBlank() || passwordResetBusy) return
        scope.launch {
            passwordResetBusy = true
            authError = null
            runCatching { graph.auth.completePasswordReset(code) }
                .onSuccess {
                    passwordResetReady = true
                    accountNotice = "Choose a new password for your account."
                    refreshLibrary()
                    loadHome()
                }
                .onFailure {
                    authError = accountError(it)
                    // The reset dialog may never open for a bad link, so surface it.
                    showToast(authError.orEmpty())
                }
            passwordResetBusy = false
        }
    }

    fun setNewPassword(password: String, confirmation: String) {
        if (passwordResetBusy) return
        val validation = AuthValidation.validateSignUp("user@revibe.app", password, confirmation)
        (validation.password ?: validation.confirmation)?.let {
            authError = it
            return
        }
        scope.launch {
            passwordResetBusy = true
            authError = null
            runCatching { graph.auth.setNewPassword(password) }
                .onSuccess {
                    passwordResetReady = false
                    accountNotice = "Password updated. You are signed in on this device."
                }
                .onFailure { authError = accountError(it) }
            passwordResetBusy = false
        }
    }

    fun cancelPasswordReset() {
        passwordRecoveryJob?.cancel()
        passwordResetReady = false
        authError = null
        scope.launch { runCatching { graph.auth.cancelPasswordReset() } }
    }

    fun updateProfile(displayName: String, avatarUrl: String) {
        if (authBusy) return
        scope.launch {
            authBusy = true
            authError = null
            accountNotice = null
            runCatching { graph.auth.updateProfile(displayName, avatarUrl) }
                .onSuccess { accountNotice = "Profile updated." }
                .onFailure { authError = accountError(it) }
            authBusy = false
        }
    }

    fun syncNow() {
        graph.sync.requestSync()
        showToast("Checking the cloud for changes…")
    }

    fun refreshImportHistory() {
        scope.launch {
            importHistoryLoading = true
            importHistory = withContext(graph.io) {
                runCatching { graph.imports.importHistory() }.getOrDefault(emptyList())
            }
            importHistoryLoading = false
        }
    }

    fun undoImport(importId: String) {
        if (undoImportBusy) return
        scope.launch {
            undoImportBusy = true
            val result = withContext(graph.io) {
                runCatching { graph.imports.undoImport(importId) }
            }
            undoImportBusy = false
            result.onSuccess { removed ->
                if (!removed.any) {
                    showToast("Nothing from that import remains to undo")
                } else {
                    val total = removed.playlists + removed.tracks + removed.likes + removed.albums +
                        removed.artists + removed.history + removed.searches
                    showToast("Removed $total imported records")
                }
                refreshImportHistory()
                refreshLibrary()
                if (route == Route.Home) loadHome()
                graph.sync.requestSync()
            }.onFailure { error ->
                showToast("Could not undo that import: ${error.message ?: "unknown error"}")
            }
        }
    }

    fun setSearchHistorySync(enabled: Boolean) {
        scope.launch {
            graph.settings.setSyncSearchHistory(enabled)
            graph.sync.refreshStatus()
            if (enabled) graph.sync.requestSync()
            showToast(if (enabled) "Search history sync on" else "Search history stays on this device")
        }
    }

    private fun accountError(error: Throwable): String = when (error) {
        is AuthException -> error.message ?: "Account request failed."
        is IllegalArgumentException -> error.message ?: "Check the form and try again."
        else -> error.message ?: "Account request failed."
    }

    fun checkForUpdates() = graph.updates.checkNow()

    /** Android calls this on resume so a cancelled installer cannot trap the gate. */
    fun onAppResumed(installedVersionCode: Int) =
        graph.updates.onReturnedFromInstaller(installedVersionCode)

    fun installUpdate() = graph.updates.installNow()

    fun remindUpdateLater() = graph.updates.remindLater()

    fun skipUpdateVersion() = graph.updates.skipVersion()

    fun dismissUpdateNotice() = graph.updates.dismissNotice()

    fun retryUpdate() {
        if (graph.updates.state.value.available != null) installUpdate() else checkForUpdates()
    }

    /**
     * Deletes only this device's local data: library, history, caches, saved
     * session and preferences. It never calls Supabase, so the account and the
     * cloud library are untouched, and the platform reset only touches its own
     * app's private storage.
     */
    fun resetAppData() {
        if (resettingAppData) return
        resettingAppData = true
        resetAppDataError = null
        resetAppDataNotice = null
        scope.launch {
            try {
                graph.player.stop()
                graph.sync.stop()
                runCatching { graph.updates.shutdownLoop() }
                graph.auth.clearLocalSession()
                withContext(graph.io) { graph.dataReset.clearLocalData() }
                // A successful relaunch replaces this process. If the build cannot
                // restart itself, tell the user instead of using the closed DB.
                if (!graph.dataReset.relaunch()) {
                    resetAppDataNotice = "Local data was reset. Close and reopen ReVibe to finish."
                    resettingAppData = false
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                resetAppDataError = error.message ?: "Could not reset local data. Close ReVibe and try again."
                resettingAppData = false
            }
        }
    }

    fun dismissResetAppDataMessages() {
        resetAppDataError = null
        resetAppDataNotice = null
    }

    /**
     * Deletes the signed-in account's synced library rows from ReVibe Cloud. The
     * local library and account are kept, and queued uploads are dropped so the
     * just-deleted rows are not immediately re-sent.
     */
    fun resetCloudData() {
        if (cloudResetBusy) return
        if (accountState.value !is AccountState.SignedIn) {
            openAuthModal()
            return
        }
        cloudResetBusy = true
        cloudResetError = null
        cloudResetNotice = null
        scope.launch {
            try {
                graph.sync.resetCloudData()
                cloudResetNotice = "Cloud data deleted. This device's local library is unchanged."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                cloudResetError = error.message ?: "Could not delete cloud data."
            } finally {
                cloudResetBusy = false
            }
        }
    }

    fun dismissCloudResetMessages() {
        cloudResetError = null
        cloudResetNotice = null
    }

    fun shutdown() {
        graph.updates.shutdownLoop()
        runCatching { graph.player.release() }
        runCatching { graph.youtube.close() }
        (graph.streamResolver as? AutoCloseable)?.let { runCatching { it.close() } }
        scope.cancel()
    }

    private suspend fun loadPlaylistCovers(playlists: List<Playlist>): Map<String, List<String>> = coroutineScope {
        playlists.map { playlist ->
            async {
                playlist.id to graph.library.playlistTrackEntries(playlist.id)
                    .mapNotNull { it.track.artworkUrl ?: it.track.localPath }
                    .distinct()
                    .take(4)
            }
        }.awaitAll().toMap()
    }

    private data class LibrarySnapshot(
        val likedTracks: List<Track>,
        val likedIds: Set<String>,
        val playlists: List<Playlist>,
        val likedAlbums: List<Album>,
        val followedArtists: List<Artist>,
        val playlistCovers: Map<String, List<String>>,
    )

}

fun Album.toMediaItem() = MediaItem(
    id = id,
    title = title,
    subtitle = artist,
    imageUrl = artworkUrl,
    album = this,
)

fun Track.toMediaItem() = MediaItem(
    id = id,
    title = title,
    subtitle = artist,
    imageUrl = artworkUrl,
    track = this,
)

private fun marketLabel(market: String): String = when (market.uppercase()) {
    "IN" -> "Indian"
    "US" -> "US"
    "GB" -> "UK"
    "DE" -> "German"
    "AU" -> "Australian"
    "JP" -> "Japanese"
    "BR" -> "Brazilian"
    "FR" -> "French"
    else -> market.uppercase()
}

fun Artist.toMediaItem() = MediaItem(
    id = id,
    title = name,
    subtitle = genre ?: "Artist",
    imageUrl = imageUrl,
    round = true,
    artist = this,
)
