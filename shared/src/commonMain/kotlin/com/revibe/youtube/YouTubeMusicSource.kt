package com.revibe.youtube

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.bodyAsTextLimited
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeClient
import com.revibe.catalog.ArtistRecommendationSeed
import com.revibe.catalog.CatalogSource
import com.revibe.model.Album
import com.revibe.model.AlbumDetail
import com.revibe.model.Artist
import com.revibe.model.ArtistDetail
import com.revibe.model.MusicSourceId
import com.revibe.image.highResolutionArtworkUrl
import com.revibe.model.SearchContinuations
import com.revibe.model.SearchKind
import com.revibe.model.SearchPage
import com.revibe.model.SearchResults
import com.revibe.model.Track
import io.ktor.client.HttpClient
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.sequences.SequenceScope

enum class YouTubeAvailability(val label: String) {
    AVAILABLE("Available"),
    INITIALIZING("Initializing"),
    AUTHENTICATION_REQUIRED("Sign-in required"),
    STREAM_UNAVAILABLE("Stream unavailable"),
    UNSUPPORTED_TRANSPORT("Unsupported transport"),
    NETWORK_ERROR("Network error"),
    REGION_UNAVAILABLE("Region unavailable"),
    API_ERROR("API error"),
}

data class NativeQueuePage(
    val seedVideoId: String,
    val tracks: List<Track>,
    val continuation: String?,
)

data class YouTubeStream(
    val url: String,
    val headers: Map<String, String>,
    val mimeType: String?,
    val codecs: String?,
    val itag: Int,
    val bitrate: Int?,
    val sampleRate: Int?,
    val expiresAtEpochMs: Long?,
    val clientName: String,
    val note: String,
) {
    override fun toString(): String =
        "YouTubeStream(itag=$itag, mime=$mimeType, codecs=$codecs, bitrate=$bitrate, " +
            "sampleRate=$sampleRate, client=$clientName)"
}

class YouTubeSourceException(
    val status: YouTubeAvailability,
    override val message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * YouTube Music through InnerTubeX. Search/browse calls use the public
 * WEB_REMIX client; playback uses InnerTubeX's extraction stack and currently
 * accepts only progressive MP4/AAC, which the desktop FFmpeg engine decodes.
 * SABR/UMP and WebM/Opus are reported as UNSUPPORTED_TRANSPORT by the resolver,
 * not silently dropped, and local files remain independently playable.
 */
class YouTubeMusicSource(
    private val http: HttpClient,
) : CatalogSource, AutoCloseable {
    override val id: MusicSourceId = MusicSourceId.YOUTUBE_MUSIC
    override val displayName: String = "Online catalog"
    override val idPrefix: String = "ytm:"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val initMutex = Mutex()
    private val cacheMutex = Mutex()
    private val resolveMutex = Mutex()
    private var tube: InnerTube? = null
    private var extractor: InnerTubeExtractor? = null
    private val streamCache = LinkedHashMap<String, CachedStream>(32, 0.75f, true)
    /** Shared extraction work: prefetch and a click must never duplicate a request. */
    private val inFlight = mutableMapOf<String, CompletableDeferred<YouTubeStream>>()

    private val _status = MutableStateFlow(YouTubeAvailability.INITIALIZING)
    val status: StateFlow<YouTubeAvailability> = _status.asStateFlow()

    private val _diagnostic = MutableStateFlow("Waiting for the first request")
    val diagnostic: StateFlow<String> = _diagnostic.asStateFlow()


    private data class CachedStream(val stream: YouTubeStream, val validUntilMs: Long)

    // ------------------------------------------------------------------ search

    override suspend fun searchTracks(query: String, market: String, limit: Int): List<Track> =
        searchRendererItems(query, SONG_PARAMS)
            .mapNotNull { parseSong(it) }
            .distinctBy { it.id }
            .take(limit)

    override suspend fun searchAlbums(query: String, market: String, limit: Int): List<Album> =
        searchRendererItems(query, ALBUM_PARAMS)
            .mapNotNull { parseAlbum(it) }
            .distinctBy { it.id }
            .take(limit)

    override suspend fun searchArtists(query: String, market: String, limit: Int): List<Artist> =
        searchRendererItems(query, ARTIST_PARAMS)
            .mapNotNull { parseArtist(it) }
            .distinctBy { it.id }
            .take(limit)

    override suspend fun searchPlaylists(query: String, market: String, limit: Int): List<Album> =
        searchRendererItems(query, PLAYLIST_PARAMS)
            .mapNotNull { parsePlaylist(it) }
            .distinctBy { it.id }
            .take(limit)

    /**
     * The official YouTube Music home "Song mixes" shelf. Radio/mix ids (RD...)
     * identify provider-generated mixes; user-created PL... playlists are
     * deliberately rejected.
     */
    @Suppress("UNUSED_PARAMETER")
    override suspend fun officialMixes(market: String): List<Album> {
        val response = apiRequest("official mixes") { client ->
            client.browse(YouTubeClient.WEB_REMIX, "FEmusic_home")
        }
        val root = parseJson(response)
        val shelves = root.findAll("musicCarouselShelfRenderer").toList()
        val mixShelves = shelves.filter { shelf ->
            shelf.obj("header")
                ?.obj("musicCarouselShelfBasicHeaderRenderer")
                ?.obj("title")
                ?.firstText()
                ?.contains("mix", ignoreCase = true) == true
        }
        fun officialItems(from: List<JsonObject>): List<Album> = from
            .flatMap { shelf ->
                shelf.findAll("musicTwoRowItemRenderer")
                    .mapNotNull { renderer -> parseOfficialMix(renderer) }
                    .toList()
            }
            .distinctBy { it.id }

        // Only cards from an actual mix shelf are accepted. Falling back to the
        // rest of Home used to surface ordinary editorial playlists as mixes.
        return officialItems(mixShelves).take(20)
    }

    /**
     * Builds account-free "My Mix" cards from the user's own history. Each card
     * is the real YouTube Music RDAMVM<videoId> radio queue for one recently
     * played seed, so opening it uses the provider's normal playlist detail and
     * playback path instead of a locally invented track list.
     */
    suspend fun mixesForHistory(history: List<Track>, limit: Int = 5): List<Album> = coroutineScope {
        val seeds = history.asSequence()
            .filter { it.source == MusicSourceId.YOUTUBE_MUSIC }
            .filter { it.artist.isNotBlank() }
            .filter { it.id.startsWith("${idPrefix}track:") }
            .distinctBy { it.id }
            .distinctBy { it.artist.trim().lowercase() }
            .take(limit)
            .toList()
        if (seeds.isEmpty()) return@coroutineScope emptyList()

        val permits = Semaphore(3)
        val mixes = seeds.map { seed ->
            async {
                permits.withPermit {
                    val page = try {
                        nativeQueue(seed, limit = 30)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        null
                    } ?: return@withPermit null
                    val tracks = page.tracks.distinctBy { it.id }
                    if (tracks.size < 2) return@withPermit null
                    val videoId = page.seedVideoId.ifBlank {
                        seed.id.removePrefix("${idPrefix}track:")
                    }
                    if (videoId.isBlank()) return@withPermit null
                    val lineup = tracks.map { it.artist }
                        .filter { it.isNotBlank() && it != "Unknown artist" }
                        .distinctBy { it.trim().lowercase() }
                        .take(3)
                        .joinToString(", ")
                    Album(
                        id = "${idPrefix}playlist:RDAMVM$videoId",
                        title = "",
                        artist = lineup.ifBlank { seed.artist },
                        artworkUrl = tracks.firstNotNullOfOrNull { it.artworkUrl } ?: seed.artworkUrl,
                        trackCount = tracks.size,
                        genre = "Mixed for you",
                        artistId = seed.artistId,
                        source = MusicSourceId.YOUTUBE_MUSIC,
                        isPlaylist = true,
                    )
                }
            }
        }.awaitAll().filterNotNull()

        mixes.mapIndexed { index, mix -> mix.copy(title = "My Mix ${index + 1}") }
    }

    /**
     * YouTube Music's editorial "India's biggest hits" shelf. The signed-in home
     * feed exposes it as a carousel; signed-out providers sometimes return a
     * reduced home page, so fall back to the public YouTube Music editorial
     * playlists shown in that shelf. Cards still use live provider metadata.
     */
    @Suppress("UNUSED_PARAMETER")
    override suspend fun officialIndiaHits(market: String): List<Album> {
        val response = runCatching {
            apiRequest("India's biggest hits") { client ->
                client.browse(YouTubeClient.WEB_REMIX, "FEmusic_home")
            }
        }.getOrNull()
        if (response != null) {
            val root = parseJson(response)
            val shelf = root.findAll("musicCarouselShelfRenderer").firstOrNull { shelf ->
                val title = shelf.shelfHeaderTitle().orEmpty()
                title.contains("india", ignoreCase = true) &&
                    title.contains("biggest", ignoreCase = true) &&
                    title.contains("hit", ignoreCase = true)
            }
            val cards = shelf?.findAll("musicTwoRowItemRenderer")
                ?.mapNotNull { parsePlaylist(it) }
                ?.distinctBy { it.id }
                ?.take(14)
                ?.toList()
                .orEmpty()
            if (cards.isNotEmpty()) return cards
        }

        val editorial = listOf(
            "RDCLAK5uy_lfo22BK5u0gl3V2GBhU0HtYFizGf4XEZA" to "Hits of 2026 (So Far)",
            "RDCLAK5uy_mypHeJ-B5f7-OgrxJcXeiHSotjIJ_UDhQ" to "Bollywood Romance Hitlist",
            "RDCLAK5uy_krbBs7P2iEb30IODyVbiOXWyhZtAIX9Uk" to "Uncut Bollywood",
            "RDCLAK5uy_n9Fbdw7e6ap-98_A-8JYBmPv64v-Uaq1g" to "Bollywood Hitlist",
            "RDCLAK5uy_kjNBBWqyQ_Cy14B0P4xrcKgd39CRjXXKk" to "Bollywood Dance Hitlist",
        )
        val charts = runCatching { indiaChartCards() }.getOrDefault(emptyList())
        val cards = coroutineScope {
            editorial.map { (playlistId, title) ->
                async { playlistCard(playlistId, title) }
            }.awaitAll().filterNotNull()
        }
        return (charts + cards).distinctBy { it.id }.take(14)
    }

    /** Public India chart cards are a reliable signed-out fallback with playable items. */
    private suspend fun indiaChartCards(): List<Album> {
        val response = apiRequest("India charts") { client ->
            client.browse(YouTubeClient.WEB_REMIX, "FEmusic_charts")
        }
        val root = parseJson(response)
        return root.findAll("musicCarouselShelfRenderer")
            .filter { shelf ->
                val title = shelf.shelfHeaderTitle().orEmpty()
                title.contains("chart", ignoreCase = true) || title.contains("india", ignoreCase = true)
            }
            .flatMap { shelf ->
                shelf.findAll("musicTwoRowItemRenderer")
                    .mapNotNull { renderer -> parsePlaylist(renderer) ?: parseAlbumCard(renderer) }
                    .toList()
            }
            .distinctBy { it.id }
            .take(8)
            .toList()
    }

    /** Lightweight playlist header used for the provider's editorial cards. */
    private suspend fun playlistCard(playlistId: String, fallbackTitle: String): Album? {
        val root = runCatching {
            val response = apiRequest("playlist card") { client ->
                client.browse(YouTubeClient.WEB_REMIX, "VL$playlistId")
            }
            parseJson(response)
        }.getOrNull() ?: return null
        val header = findHeader(root)
        val hasRows = root.findAll("musicResponsiveListItemRenderer").any()
        if (header == null && !hasRows) return null
        return Album(
            id = "${idPrefix}playlist:$playlistId",
            title = fallbackTitle,
            artist = header?.artist?.takeIf { !it.contains("playlist", ignoreCase = true) }
                ?: "YouTube Music",
            artworkUrl = header?.artwork
                ?: root.findAll("musicThumbnailRenderer").firstOrNull()?.thumbnailUrl()
                ?: root.findAll("musicResponsiveListItemRenderer").firstOrNull()?.thumbnailUrl(),
            trackCount = 0,
            genre = "YouTube Music editorial",
            source = MusicSourceId.YOUTUBE_MUSIC,
            isPlaylist = true,
        )
    }

    /**
     * The initial search is fetched per tab so each tab keeps its own provider
     * continuation token. That lets the Android list append the next page when
     * the user reaches the bottom instead of stopping at the first response.
     */
    override suspend fun searchAll(query: String, market: String, limit: Int): SearchResults = coroutineScope {
        if (query.isBlank()) return@coroutineScope SearchResults(query)
        val songsPage = async { fetchSearchPage(query, SONG_PARAMS, continuation = null) }
        val albumsPage = async { fetchSearchPage(query, ALBUM_PARAMS, continuation = null) }
        val artistsPage = async { fetchSearchPage(query, ARTIST_PARAMS, continuation = null) }
        val playlistsPage = async { fetchSearchPage(query, PLAYLIST_PARAMS, continuation = null) }
        val songs = songsPage.await()
        val albums = albumsPage.await()
        val artists = artistsPage.await()
        val playlists = playlistsPage.await()
        return@coroutineScope SearchResults(
            query = query,
            tracks = songs.items.mapNotNull { parseSong(it) }.distinctBy { it.id }.take(limit),
            albums = albums.items.mapNotNull { parseAlbum(it) }.distinctBy { it.id }
                .take((limit * 2 / 3).coerceAtLeast(6)),
            artists = artists.items.mapNotNull { parseArtist(it) }.distinctBy { it.id }
                .take((limit / 3).coerceAtLeast(4)),
            playlists = playlists.items.mapNotNull { parsePlaylist(it) }.distinctBy { it.id }
                .take((limit / 3).coerceAtLeast(4)),
            continuations = SearchContinuations(
                songs = songs.continuation,
                albums = albums.continuation,
                artists = artists.continuation,
                playlists = playlists.continuation,
            ),
        )
    }

    override suspend fun searchPage(
        query: String,
        market: String,
        kind: SearchKind,
        continuation: String,
        limit: Int,
    ): SearchPage {
        val params = when (kind) {
            SearchKind.SONGS -> SONG_PARAMS
            SearchKind.ALBUMS -> ALBUM_PARAMS
            SearchKind.ARTISTS -> ARTIST_PARAMS
            SearchKind.PLAYLISTS -> PLAYLIST_PARAMS
        }
        val page = fetchSearchPage(query, params, continuation)
        return when (kind) {
            SearchKind.SONGS -> SearchPage(
                kind = kind,
                tracks = page.items.mapNotNull { parseSong(it) }.distinctBy { it.id }.take(limit),
                next = page.continuation.takeIf { page.items.isNotEmpty() },
            )
            SearchKind.ALBUMS -> SearchPage(
                kind = kind,
                albums = page.items.mapNotNull { parseAlbum(it) }.distinctBy { it.id }.take(limit),
                next = page.continuation.takeIf { page.items.isNotEmpty() },
            )
            SearchKind.ARTISTS -> SearchPage(
                kind = kind,
                artists = page.items.mapNotNull { parseArtist(it) }.distinctBy { it.id }.take(limit),
                next = page.continuation.takeIf { page.items.isNotEmpty() },
            )
            SearchKind.PLAYLISTS -> SearchPage(
                kind = kind,
                playlists = page.items.mapNotNull { parsePlaylist(it) }.distinctBy { it.id }.take(limit),
                next = page.continuation.takeIf { page.items.isNotEmpty() },
            )
        }
    }

    private data class RawSearchPage(val items: List<JsonObject>, val continuation: String?)

    private suspend fun fetchSearchPage(
        query: String,
        params: String?,
        continuation: String?,
    ): RawSearchPage {
        val response = apiRequest(if (continuation == null) "search" else "search continuation") { client ->
            if (continuation == null) {
                client.search(YouTubeClient.WEB_REMIX, query, params = params)
            } else {
                client.search(YouTubeClient.WEB_REMIX, query, continuation = continuation)
            }
        }
        val root = parseJson(response)
        val section = root.obj("continuationContents")?.obj("musicShelfContinuation")
            ?: root.obj("contents")?.obj("tabbedSearchResultsRenderer")
            ?: root
        val items = section.findAll("musicResponsiveListItemRenderer").toList() +
            section.findAll("musicTwoRowItemRenderer").toList()
        val token = searchContinuationToken(root)
        return RawSearchPage(items, token)
    }

    private fun searchContinuationToken(root: JsonObject): String? =
        root.findAll("continuationCommand").firstNotNullOfOrNull { it.str("token") }
            ?: root.findAll("nextContinuationData").firstNotNullOfOrNull { it.str("continuation") }
            ?: root.findAll("reloadContinuationData").firstNotNullOfOrNull { it.str("continuation") }

    private suspend fun searchRendererItems(query: String, params: String): List<JsonObject> {
        if (query.isBlank()) return emptyList()
        return fetchSearchPage(query, params, continuation = null).items
    }

    /**
     * The native YouTube Music "Up next" queue. InnerTubeX's `next()` returns a
     * `musicQueueRenderer` playlist panel in provider order, plus a radio
     * continuation token. We never rank or reorder these rows; the only extra
     * work is parsing metadata and deduplicating against the local queue.
     */
    suspend fun nativeQueue(
        track: Track,
        continuation: String? = null,
        limit: Int = 50,
    ): NativeQueuePage {
        val videoId = track.id.removePrefix("${idPrefix}track:").substringAfter("track:")
        if (videoId.isBlank()) return NativeQueuePage("", emptyList(), null)
        val response = apiRequest(if (continuation == null) "native queue" else "native queue continuation") { client ->
            if (continuation == null) {
                client.next(YouTubeClient.WEB_REMIX, videoId = videoId, playlistId = "RDAMVM$videoId")
            } else {
                client.next(YouTubeClient.WEB_REMIX, continuation = continuation)
            }
        }
        val root = parseJson(response)
        val queueRoot = root.findAll("musicQueueRenderer").firstOrNull()?.obj("content")?.obj("playlistPanelRenderer")
            ?: root.findAll("playlistPanelRenderer").firstOrNull()
            ?: root.findAll("playlistPanelContinuation").firstOrNull()
            ?: root
        val tracks = queueRoot.findAll("playlistPanelVideoRenderer")
            .mapNotNull { parsePlaylistPanelVideo(it) }
            .toList()
        val token = queueContinuation(queueRoot) ?: if (queueRoot !== root) queueContinuation(root) else null
        return NativeQueuePage(
            seedVideoId = videoId,
            tracks = tracks.take(limit),
            continuation = token,
        )
    }

    private fun queueContinuation(root: JsonObject): String? {
        for (key in listOf("nextRadioContinuationData", "nextContinuationData", "reloadContinuationData")) {
            root.findAll(key).firstNotNullOfOrNull { it.str("continuation") }?.let { return it }
        }
        return root.findAll("continuationCommand").firstNotNullOfOrNull { it.str("token") }
    }

    /** Pagination is supported by the provider even though the current shelf UI does not need it yet. */
    suspend fun searchContinuation(query: String, continuation: String, limit: Int = 24): Pair<List<Track>, String?> {
        val response = apiRequest("search continuation") { client ->
            client.search(YouTubeClient.WEB_REMIX, query, continuation = continuation)
        }
        val root = parseJson(response)
        val section = root.obj("continuationContents")?.obj("musicShelfContinuation") ?: root
        val tracks = section.findAll("musicResponsiveListItemRenderer")
            .mapNotNull { parseSong(it) }
            .distinctBy { it.id }
            .take(limit)
            .toList()
        val token = searchContinuationToken(root)
        return tracks to token
    }

    // ------------------------------------------------------------------- album

    override suspend fun album(albumId: String, market: String): AlbumDetail {
        val playlistPrefix = "${idPrefix}playlist:"
        val isPlaylist = albumId.startsWith(playlistPrefix)
        val rawId = when {
            isPlaylist -> albumId.removePrefix(playlistPrefix)
            else -> albumId.substringAfter("${idPrefix}album:").ifBlank { albumId.removePrefix(idPrefix) }
        }
        // Radio mixes (RDAMVM<videoId>) have no browsable VL page. Resolve them
        // through the same native queue used for playback and Up next.
        if (rawId.startsWith("RDAMVM")) return radioMixDetail(albumId, rawId)
        val browseId = when {
            rawId.startsWith("MPRE") -> rawId
            rawId.startsWith("VL") -> rawId
            isPlaylist -> "VL$rawId"
            rawId.startsWith("OLAK5uy_") || rawId.startsWith("RD") -> "VL$rawId"
            else -> rawId
        }
        val response = apiRequest("album") { client ->
            client.browse(YouTubeClient.WEB_REMIX, browseId)
        }
        val root = parseJson(response)
        val header = findHeader(root)
        val title = header?.title ?: "Unknown album"
        val artist = header?.artist ?: "Unknown artist"
        val artwork = header?.artwork
        val year = header?.year
        var tracks = root.findAll("musicResponsiveListItemRenderer")
            .mapNotNull { renderer ->
                parseSong(
                    renderer = renderer,
                    albumFallback = title,
                    albumIdFallback = albumId,
                    artworkFallback = artwork,
                    artistFallback = artist,
                    // Album track rows usually carry no thumbnail of their own. Use
                    // each video's artwork instead of repeating the release cover
                    // for every song.
                    preferVideoArtwork = true,
                )
            }
            .distinctBy { it.id }
            .toList()
        // User playlists routinely omit row lengths. The provider's queue for the
        // same playlist does include them, so one follow-up request fills them all.
        if (tracks.any { it.durationMs <= 0 }) {
            val seedVideoId = tracks.firstNotNullOfOrNull { videoIdOf(it) }
            val queuePlaylistId = when {
                isPlaylist -> rawId
                else -> root.findAll("watchPlaylistEndpoint")
                    .mapNotNull { endpoint -> endpoint.str("playlistId") }
                    .firstOrNull { it.startsWith("OLAK5uy_") || it.startsWith("RD") }
            }
            if (seedVideoId != null && queuePlaylistId != null) {
                val durations = playlistDurations(queuePlaylistId, seedVideoId)
                if (durations.isNotEmpty()) {
                    tracks = tracks.map { track ->
                        if (track.durationMs > 0) track
                        else track.copy(durationMs = durations[videoIdOf(track)] ?: 0)
                    }
                }
            }
        }
        val album = Album(
            id = albumId,
            title = title,
            artist = artist,
            artworkUrl = artwork ?: tracks.firstOrNull()?.artworkUrl,
            year = year,
            trackCount = tracks.size,
            genre = if (isPlaylist) "Online playlist" else "Online catalog",
            artistId = header?.artistId,
            source = MusicSourceId.YOUTUBE_MUSIC,
            isPlaylist = isPlaylist,
        )
        return AlbumDetail(album, tracks)
    }

    private suspend fun radioMixDetail(albumId: String, playlistId: String): AlbumDetail {
        val videoId = playlistId.removePrefix("RDAMVM")
        require(videoId.isNotBlank()) { "Radio mix has no seed video id" }
        val seed = Track(
            id = "${idPrefix}track:$videoId",
            title = "",
            artist = "",
            album = "",
            durationMs = 0,
        )
        val tracks = nativeQueue(seed, limit = 60).tracks.distinctBy { it.id }
        val lineup = tracks.map { it.artist }
            .filter { it.isNotBlank() && it != "Unknown artist" }
            .distinctBy { it.trim().lowercase() }
            .take(3)
            .joinToString(", ")
        val album = Album(
            id = albumId,
            title = "My Mix",
            artist = lineup.ifBlank { "YouTube Music" },
            artworkUrl = tracks.firstNotNullOfOrNull { it.artworkUrl },
            trackCount = tracks.size,
            genre = "Mixed for you",
            source = MusicSourceId.YOUTUBE_MUSIC,
            isPlaylist = true,
        )
        return AlbumDetail(album, tracks)
    }

    // ------------------------------------------------------------------ artist

    override suspend fun artist(artistId: String, market: String): ArtistDetail {
        val rawId = artistId.substringAfter("${idPrefix}artist:")
            .ifBlank { artistId.removePrefix(idPrefix) }
        val response = apiRequest("artist") { client ->
            client.browse(YouTubeClient.WEB_REMIX, rawId)
        }
        val root = parseJson(response)
        val header = findHeader(root)
        val name = header?.title ?: "Unknown artist"
        val topTracks = root.findAll("musicResponsiveListItemRenderer")
            .mapNotNull { parseSong(it) }
            .distinctBy { it.id }
            .take(10)
            .toList()
        val albums = root.findAll("musicTwoRowItemRenderer")
            .mapNotNull { parseAlbumCard(it, artistFallback = name) }
            .distinctBy { it.id }
            .take(40)
            .toList()
        val tracks = if (topTracks.isNotEmpty()) topTracks else searchTracks(name, market, 10)
        val artist = Artist(
            id = artistId,
            name = name,
            imageUrl = header?.artwork ?: albums.firstOrNull()?.artworkUrl,
            genre = "Online catalog",
            source = MusicSourceId.YOUTUBE_MUSIC,
        )
        return ArtistDetail(artist = artist, topTracks = tracks, albums = albums)
    }

    override suspend fun albumsForArtist(artistId: String, market: String, limit: Int): List<Album> =
        artist(artistId, market).albums.take(limit)

    /**
     * Reads the artist page's real "Albums", "Featured on" and "Fans might also
     * like" shelves. Unlike a plain album search, "Albums" never mixes in the
     * "Singles and EPs" shelf, and the featured playlists are the YouTube Music
     * editorial ones the provider already associates with this artist.
     */
    override suspend fun recommendationSeed(artistId: String, market: String): ArtistRecommendationSeed {
        val rawId = artistId.substringAfter("${idPrefix}artist:")
            .ifBlank { artistId.removePrefix(idPrefix) }
        if (rawId.isBlank()) return ArtistRecommendationSeed()
        val response = apiRequest("artist recommendations") { client ->
            client.browse(YouTubeClient.WEB_REMIX, rawId)
        }
        val root = parseJson(response)
        val pageArtist = findHeader(root)?.title
        val albums = mutableListOf<Album>()
        val playlists = mutableListOf<Album>()
        val related = mutableListOf<Artist>()
        root.findAll("musicCarouselShelfRenderer").forEach { shelf ->
            val header = shelf.shelfHeaderTitle()?.lowercase().orEmpty()
            when {
                header.startsWith("albums") -> shelf.findAll("musicTwoRowItemRenderer").forEach { item ->
                    // The provider keeps singles and EPs in a separate shelf; this
                    // metadata check is a second guard against a mixed response.
                    val subtitle = item.obj("subtitle")?.firstText().orEmpty()
                    if (!subtitle.contains("single", ignoreCase = true) &&
                        !subtitle.contains("ep", ignoreCase = true)
                    ) {
                        parseAlbumCard(item, artistFallback = pageArtist)
                            ?.copy(artistId = "${idPrefix}artist:$rawId")
                            ?.let(albums::add)
                    }
                }
                header.contains("featured on") -> shelf.findAll("musicTwoRowItemRenderer").forEach { item ->
                    parseArtistPlaylistCard(item)?.let(playlists::add)
                }
                header.contains("might also like") ||
                    header.contains("similar artists") -> shelf.findAll("musicTwoRowItemRenderer").forEach { item ->
                    parseRelatedArtistCard(item)?.let(related::add)
                }
            }
        }
        return ArtistRecommendationSeed(
            albums = albums.distinctBy { it.id }.take(30),
            playlists = playlists.distinctBy { it.id }.take(10),
            relatedArtists = related.distinctBy { it.id }.take(10),
        )
    }

    private fun JsonObject.shelfHeaderTitle(): String? {
        val header = obj("header") ?: return null
        return header.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title")?.firstText()
            ?: header.obj("title")?.firstText()
    }

    private fun parseArtistPlaylistCard(renderer: JsonObject): Album? {
        val title = renderer.obj("title")?.firstText()?.takeIf { it.isNotBlank() } ?: return null
        val browseId = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
        val playlistId = when {
            browseId?.startsWith("VL") == true -> browseId.removePrefix("VL")
            browseId?.startsWith("PL") == true -> browseId
            else -> renderer.findAll("watchPlaylistEndpoint")
                .mapNotNull { endpoint -> endpoint.str("playlistId") }
                .firstOrNull { it.startsWith("PL") || it.startsWith("RD") }
        } ?: return null
        if (!playlistId.startsWith("PL") && !playlistId.startsWith("RD")) return null
        val subtitle = renderer.obj("subtitle")?.firstText().orEmpty()
        val owner = subtitle.split('•')
            .map(String::trim)
            .firstOrNull { part ->
                part.isNotBlank() && part != "Playlist" && part.toIntOrNull() == null &&
                    !part.contains("view", ignoreCase = true)
            }
            ?: "YouTube Music"
        return Album(
            id = "${idPrefix}playlist:$playlistId",
            title = title,
            artist = owner,
            artworkUrl = renderer.thumbnailUrl(),
            trackCount = 0,
            genre = "YouTube Music playlist",
            source = MusicSourceId.YOUTUBE_MUSIC,
            isPlaylist = true,
        )
    }

    private fun parseRelatedArtistCard(renderer: JsonObject): Artist? {
        val name = renderer.obj("title")?.firstText()?.takeIf { it.isNotBlank() } ?: return null
        val browse = renderer.obj("navigationEndpoint")?.obj("browseEndpoint") ?: return null
        val pageType = browse.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.str("pageType")
        val browseId = browse.str("browseId") ?: return null
        if (pageType != "MUSIC_PAGE_TYPE_ARTIST" && !browseId.startsWith("UC")) return null
        return Artist(
            id = "${idPrefix}artist:$browseId",
            name = name,
            imageUrl = renderer.thumbnailUrl(),
            genre = "Online catalog",
            source = MusicSourceId.YOUTUBE_MUSIC,
        )
    }

    override suspend fun tracksForArtist(artistId: String, artistName: String, market: String, limit: Int): List<Track> =
        artist(artistId, market).topTracks.take(limit)

    /**
     * Fills lengths for tracks saved before their duration was known. Tracks that
     * came from one playlist share a single queue request; anything left is looked
     * up from the provider's video metadata, with bounded concurrency.
     */
    suspend fun durationsFor(tracks: List<Track>): Map<String, Long> {
        val pending = tracks.filter { it.durationMs <= 0 && videoIdOf(it) != null }
        if (pending.isEmpty()) return emptyMap()
        val resolved = mutableMapOf<String, Long>()

        pending.groupBy { track ->
            track.albumId?.takeIf { it.startsWith("${idPrefix}playlist:") }
                ?.removePrefix("${idPrefix}playlist:")
        }.forEach { (playlistId, group) ->
            if (playlistId.isNullOrBlank()) return@forEach
            val seed = group.firstNotNullOfOrNull { videoIdOf(it) } ?: return@forEach
            val durations = runCatching { playlistDurations(playlistId, seed) }.getOrDefault(emptyMap())
            group.forEach { track ->
                videoIdOf(track)?.let { videoId -> durations[videoId]?.let { resolved[track.id] = it } }
            }
        }

        val remaining = pending.filter { it.id !in resolved }.take(MAX_DURATION_LOOKUPS)
        if (remaining.isNotEmpty()) {
            val permits = Semaphore(4)
            val fetched = coroutineScope {
                remaining.map { track ->
                    async {
                        permits.withPermit { track.id to videoDuration(videoIdOf(track).orEmpty()) }
                    }
                }.awaitAll()
            }
            fetched.forEach { (id, duration) -> if (duration > 0) resolved[id] = duration }
        }
        return resolved
    }

    private suspend fun playlistDurations(playlistId: String, seedVideoId: String): Map<String, Long> {
        if (playlistId.isBlank() || seedVideoId.isBlank()) return emptyMap()
        val response = runCatching {
            apiRequest("playlist lengths") { client ->
                client.next(YouTubeClient.WEB_REMIX, videoId = seedVideoId, playlistId = playlistId)
            }
        }.getOrNull() ?: return emptyMap()
        val root = runCatching { parseJson(response) }.getOrNull() ?: return emptyMap()
        return buildMap {
            root.findAll("playlistPanelVideoRenderer").forEach { row ->
                val videoId = row.str("videoId")
                    ?: row.findAll("watchEndpoint").firstNotNullOfOrNull { it.str("videoId") }
                    ?: return@forEach
                val duration = durationFromRenderer(row)
                if (duration > 0) put(videoId, duration)
            }
        }
    }

    private suspend fun videoDuration(videoId: String): Long {
        if (videoId.isBlank()) return 0
        val response = runCatching {
            apiRequest("track length") { client -> client.player(YouTubeClient.WEB_REMIX, videoId) }
        }.getOrNull() ?: return 0
        val root = runCatching { parseJson(response) }.getOrNull() ?: return 0
        val seconds = root.findAll("videoDetails").firstOrNull()?.str("lengthSeconds")?.toLongOrNull()
            ?: return 0
        return (seconds * 1000).coerceAtLeast(0)
    }

    private fun durationFromRenderer(renderer: JsonObject): Long {
        renderer.str("lengthSeconds")?.toLongOrNull()?.takeIf { it > 0 }?.let { return it * 1000 }
        renderer.findAll("lengthText").forEach { length ->
            val text = length.str("simpleText")
                ?: length.textRuns().joinToString("") { run -> run.str("text") ?: "" }
                    .takeIf { it.isNotBlank() }
            val duration = parseClock(text)
            if (duration > 0) return duration
        }
        return renderer.fixedColumnTexts().firstNotNullOfOrNull { text ->
            parseClock(text).takeIf { it > 0 }
        } ?: 0
    }

    private fun videoIdOf(track: Track): String? {
        val prefix = "${idPrefix}track:"
        if (!track.id.startsWith(prefix)) return null
        return track.id.removePrefix(prefix).takeIf { it.isNotBlank() }
    }

    // --------------------------------------------------------------- playback

    /**
     * Resolves a track to the best free-account audio stream Revibe can decode.
     *
     * Free YouTube Music exposes five audio-only formats. Their bitrates line up
     * with the required preference order, so a single `AudioQuality.HIGH`
     * request selects 251 (Opus 160k) before 140 (AAC 128k), then 250 (Opus
     * 70k), 249 (Opus 50k) and 139 (AAC 48k). Protected formats such as 141 are
     * rejected and never requested with premium capabilities. If adaptive
     * audio is unavailable the documented progressive client is the fallback.
     */
    suspend fun resolveStream(track: Track, forceRefresh: Boolean = false): YouTubeStream {
        val videoId = track.id.removePrefix("${idPrefix}track:")
        require(videoId.isNotBlank()) { "Catalog track has no video id" }

        if (!forceRefresh) {
            cachedStream(videoId)?.let { return it }
        } else {
            cacheMutex.withLock { streamCache.remove(videoId) }
        }

        // Prefetch and an immediate click share one extraction. Without this,
        // clicking Next while the prefetch is still running starts a second
        // player request for exactly the same video.
        val pending = CompletableDeferred<YouTubeStream>()
        var joined: CompletableDeferred<YouTubeStream>? = null
        val leader = resolveMutex.withLock {
            val existing = inFlight[videoId]
            if (existing == null) {
                inFlight[videoId] = pending
                true
            } else {
                joined = existing
                false
            }
        }
        if (!leader) return joined!!.await()

        try {
            val resolved = extractCompatibleStream(track, videoId)
            rememberStream(videoId, resolved)
            pending.complete(resolved)
            return resolved
        } catch (error: Throwable) {
            pending.completeExceptionally(error)
            throw error
        } finally {
            resolveMutex.withLock {
                if (inFlight[videoId] === pending) inFlight.remove(videoId)
            }
        }
    }

    private suspend fun extractCompatibleStream(track: Track, videoId: String): YouTubeStream {
        val extraction = ensureExtractor()
        val autoHints = ContentHints(
            isExplicit = track.explicit,
            wantVideo = false,
        ).withStreamCapabilities(
            allowHls = false,
            allowSabr = false,
            allowBoundedRange = true,
            allowProgressive = true,
        )
        val progressiveHints = ContentHints(
            isExplicit = track.explicit,
            wantVideo = false,
            playbackClientOverrideId = "IOS_PRODUCER",
        ).withStreamCapabilities(
            allowHls = false,
            allowSabr = false,
            allowBoundedRange = true,
            allowProgressive = true,
        )

        data class Attempt(val label: String, val hints: ContentHints, val quality: AudioQuality)
        val attempts = listOf(
            Attempt("best-free", autoHints, AudioQuality.HIGH),
            // Defensive fallbacks: a premium-only format must never be used.
            // These only run when HIGH did not return one of the free itags.
            Attempt("auto", autoHints, AudioQuality.AUTO),
            Attempt("mp4", autoHints, AudioQuality.MP4),
            Attempt("low", autoHints, AudioQuality.LOW),
            Attempt("progressive", progressiveHints, AudioQuality.HIGH),
        )

        var incompatible: ExtractedStream? = null
        var lastFailure: StreamResolveException? = null
        for (attempt in attempts) {
            try {
                val stream = extraction.extract(videoId, attempt.hints, audioQuality = attempt.quality) ?: continue
                val accepted = if (attempt.label == "progressive") {
                    isFreeAudioStream(stream) || isProgressiveAacCompatible(stream)
                } else {
                    isFreeAudioStream(stream)
                }
                if (accepted) {
                    logSelectedStream(track, attempt.label, stream)
                    setStatus(
                        YouTubeAvailability.AVAILABLE,
                        "${attempt.label} stream ready · itag ${stream.itag}",
                    )
                    return YouTubeStream(
                        url = stream.audioUrl,
                        headers = stream.headers,
                        mimeType = stream.mimeType,
                        codecs = stream.codecs,
                        itag = stream.itag,
                        bitrate = stream.bitrate,
                        sampleRate = stream.sampleRate,
                        expiresAtEpochMs = stream.expiresAt?.toEpochMilliseconds(),
                        clientName = stream.clientName,
                        note = when {
                            stream.itag in OPUS_ITAGS -> "Online catalog · Opus"
                            stream.mimeType?.startsWith("audio/") == true -> "Online catalog · AAC"
                            else -> "Online catalog · progressive MP4/AAC"
                        },
                    )
                }
                // A format outside the free audio ladder (for example a
                // premium-only 141) is not an error by itself: try the next
                // quality request, but never fall back to it silently.
                incompatible = stream
                setStatus(
                    YouTubeAvailability.UNSUPPORTED_TRANSPORT,
                    "Skipped ${stream.mimeType ?: "unknown"} itag ${stream.itag}",
                )
            } catch (error: StreamResolveException) {
                lastFailure = error
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastFailure = StreamResolveException(
                    StreamResolveException.Reason.UNKNOWN,
                    error.message ?: "Stream extraction failed",
                    error,
                )
            }
        }

        if (incompatible != null) {
            throw YouTubeSourceException(
                YouTubeAvailability.UNSUPPORTED_TRANSPORT,
                "The catalog only returned ${incompatible.mimeType ?: "an unknown format"} " +
                    "(itag ${incompatible.itag}); no free audio-only stream ReVibe can decode was available.",
                lastFailure,
            )
        }
        val reason = lastFailure?.reason
        val status = when (reason) {
            StreamResolveException.Reason.AGE_RESTRICTED,
            StreamResolveException.Reason.EXPLICIT_UNSUPPORTED,
            -> YouTubeAvailability.AUTHENTICATION_REQUIRED
            StreamResolveException.Reason.UNAVAILABLE -> YouTubeAvailability.STREAM_UNAVAILABLE
            StreamResolveException.Reason.NETWORK -> YouTubeAvailability.NETWORK_ERROR
            StreamResolveException.Reason.NO_PLAYABLE_STREAM -> YouTubeAvailability.UNSUPPORTED_TRANSPORT
            else -> YouTubeAvailability.API_ERROR
        }
        setStatus(status, "Extraction failed: ${reason?.name ?: "UNKNOWN"}")
        throw YouTubeSourceException(
            status,
            when (reason) {
                StreamResolveException.Reason.AGE_RESTRICTED,
                StreamResolveException.Reason.EXPLICIT_UNSUPPORTED,
                -> "This track requires a signed-in session."
                StreamResolveException.Reason.NETWORK -> "Could not reach the catalog. Check your connection."
                StreamResolveException.Reason.UNAVAILABLE -> "This track is unavailable in the catalog."
                StreamResolveException.Reason.NO_PLAYABLE_STREAM ->
                    "The catalog returned no transport the desktop engine can play."
                else -> "The catalog could not resolve this track."
            },
            lastFailure,
        )
    }

    private fun logSelectedStream(track: Track, attempt: String, stream: ExtractedStream) {
        // No signed URL or header value is included. This is the selection log
        // used to verify free-account quality on real tracks.
        println(
            "[stream] selected track=\"${track.title}\" attempt=$attempt itag=${stream.itag} " +
                "mime=${stream.mimeType} codec=${stream.codecs ?: "unknown"} " +
                "bitrate=${stream.bitrate?.let { "$it bps" } ?: "unknown"} " +
                "sampleRate=${stream.sampleRate?.let { "$it Hz" } ?: "unknown"} " +
                "client=${stream.clientName}",
        )
    }

    private suspend fun cachedStream(videoId: String): YouTubeStream? = cacheMutex.withLock {
        val cached = streamCache[videoId]
        if (cached == null) return@withLock null
        if (System.currentTimeMillis() >= cached.validUntilMs) {
            streamCache.remove(videoId)
            return@withLock null
        }
        cached.stream
    }

    private suspend fun rememberStream(videoId: String, stream: YouTubeStream) {
        val now = System.currentTimeMillis()
        val validUntil = stream.expiresAtEpochMs
            ?.minus(STREAM_EXPIRY_SAFETY_MS)
            ?: (now + DEFAULT_STREAM_TTL_MS)
        if (validUntil <= now) return
        cacheMutex.withLock {
            streamCache.remove(videoId)
            streamCache[videoId] = CachedStream(stream, validUntil)
            if (streamCache.size > MAX_STREAM_CACHE) {
                streamCache.entries.firstOrNull { it.value.validUntilMs <= now }?.let {
                    streamCache.remove(it.key)
                }
            }
            while (streamCache.size > MAX_STREAM_CACHE) {
                streamCache.keys.firstOrNull()?.let(streamCache::remove)
            }
        }
    }

    // ------------------------------------------------------------------- infra

    private suspend fun ensureTube(): InnerTube {
        tube?.let { return it }
        return initMutex.withLock {
            tube ?: run {
                setStatus(YouTubeAvailability.INITIALIZING, "Starting InnerTubeX")
                val client = InnerTube(http)
                val store = RemotePlayerConfigStore(
                    httpClient = http,
                    repository = PlayerConfigRepository.disabled(),
                )
                val cipher = YouTubeCipherService(http, store)
                extractor = InnerTubeExtractor(
                    configParser = YtConfigParserImpl(http, client, store, cipherService = cipher),
                    cipherService = cipher,
                    innerTube = client,
                )
                tube = client
                setStatus(YouTubeAvailability.AVAILABLE, "InnerTubeX initialized")
                client
            }
        }
    }

    private suspend fun ensureExtractor(): InnerTubeExtractor {
        ensureTube()
        return extractor ?: error("InnerTubeX extractor unavailable")
    }

    private suspend fun apiRequest(label: String, block: suspend (InnerTube) -> HttpResponse): HttpResponse {
        val client = ensureTube()
        return try {
            val response = block(client)
            if (!response.status.isSuccess()) {
                val status = when (response.status.value) {
                    401 -> YouTubeAvailability.AUTHENTICATION_REQUIRED
                    403 -> YouTubeAvailability.REGION_UNAVAILABLE
                    else -> YouTubeAvailability.API_ERROR
                }
                setStatus(status, "$label returned HTTP ${response.status.value}")
                throw YouTubeSourceException(status, "$label returned HTTP ${response.status.value}")
            }
            response
        } catch (error: CancellationException) {
            throw error
        } catch (error: YouTubeSourceException) {
            throw error
        } catch (error: InnerTubeHttpException) {
            val status = when (error.status.value) {
                401 -> YouTubeAvailability.AUTHENTICATION_REQUIRED
                403 -> YouTubeAvailability.REGION_UNAVAILABLE
                429 -> YouTubeAvailability.API_ERROR
                in 500..599 -> YouTubeAvailability.API_ERROR
                else -> YouTubeAvailability.NETWORK_ERROR
            }
            setStatus(status, "$label HTTP ${error.status.value}")
            throw YouTubeSourceException(status, "$label failed (HTTP ${error.status.value})", error)
        } catch (error: Exception) {
            setStatus(YouTubeAvailability.NETWORK_ERROR, "$label network failure")
            throw YouTubeSourceException(
                YouTubeAvailability.NETWORK_ERROR,
                "$label failed: ${error::class.simpleName ?: "network error"}",
                error,
            )
        }
    }

    private suspend fun parseJson(response: HttpResponse): JsonObject {
        val text = response.bodyAsTextLimited(6_000_000)
        return json.parseToJsonElement(text).jsonObject
    }

    private fun setStatus(status: YouTubeAvailability, detail: String) {
        _status.value = status
        _diagnostic.value = sanitize(detail)
    }

    private fun sanitize(text: String): String =
        text.replace(Regex("https?://\\S+"), "[url]").take(220)

    override fun close() {
        runCatching { tube?.close() }
        tube = null
        extractor = null
    }

    // -------------------------------------------------------------- JSON model

    private data class Header(
        val title: String,
        val artist: String?,
        val artistId: String?,
        val artwork: String?,
        val year: Int?,
    )

    private fun findHeader(root: JsonObject): Header? {
        val candidates = listOf(
            "musicResponsiveHeaderRenderer",
            "musicDetailHeaderRenderer",
            "musicImmersiveHeaderRenderer",
        ).flatMap { key -> root.findAll(key).toList() }
        for (header in candidates) {
            val title = header.obj("title")?.firstText() ?: continue
            if (title.equals("Save this for later", ignoreCase = true)) continue
            // Album headers carry "Album • 2023" in subtitle and the artist in straplineTextOne.
            val subtitleRuns = header.obj("subtitle")?.textRuns().orEmpty()
            val straplineRuns = header.obj("straplineTextOne")?.textRuns().orEmpty()
            val metadataRuns = subtitleRuns + straplineRuns
            val artwork = header.obj("thumbnail")?.thumbnailUrl()
                ?: header.obj("thumbnailRenderer")?.thumbnailUrl()
                ?: header.obj("foregroundThumbnail")?.thumbnailUrl()
                ?: header.findAll("musicThumbnailRenderer").firstNotNullOfOrNull { it.thumbnailUrl() }
            if (artwork == null && metadataRuns.isEmpty()) continue
            val artistRun = metadataRuns.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST" }
            val artist = artistRun?.str("text")
                ?: metadataRuns.firstOrNull { run ->
                    val text = run.str("text")?.trim() ?: ""
                    text.isNotBlank() && text != "•" && text.toIntOrNull() == null &&
                        text.lowercase() !in HEADER_TYPE_WORDS && !text.endsWith(" songs", ignoreCase = true)
                }?.str("text")
            val year = metadataRuns.mapNotNull { it.str("text")?.toIntOrNull() }
                .firstOrNull { it in 1900..2100 }
            return Header(
                title = title,
                artist = artist,
                artistId = artistRun?.browseId()?.let { "${idPrefix}artist:$it" },
                artwork = artwork,
                year = year,
            )
        }
        return null
    }

    private fun parseSong(
        renderer: JsonObject,
        albumFallback: String? = null,
        albumIdFallback: String? = null,
        artworkFallback: String? = null,
        artistFallback: String? = null,
        preferVideoArtwork: Boolean = false,
    ): Track? {
        val title = renderer.flexRuns(0).firstOrNull()?.str("text")?.takeIf { it.isNotBlank() } ?: return null
        val videoId = renderer.findVideoId() ?: return null
        val runs = renderer.flexRuns(1)
        val artistRun = runs.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST" }
        val albumRun = runs.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ALBUM" }
        val artist = artistRun?.str("text")
            ?: runs.firstOrNull { run ->
                val text = run.str("text") ?: ""
                text.isNotBlank() && text != " • " && text.toIntOrNull() == null && parseClock(text) == 0L
            }?.str("text")
            ?: artistFallback
            ?: "Unknown artist"
        val album = albumRun?.str("text") ?: albumFallback ?: title
        val albumId = albumRun?.browseId()?.let { "${idPrefix}album:$it" } ?: albumIdFallback
        val duration = runs.asReversed().firstNotNullOfOrNull { run ->
            parseClock(run.str("text")).takeIf { it > 0 }
        } ?: durationFromRenderer(renderer)
        val artwork = when {
            preferVideoArtwork -> videoArtworkUrl(videoId) ?: renderer.thumbnailUrl() ?: artworkFallback
            else -> renderer.thumbnailUrl() ?: artworkFallback
        }
        val explicit = renderer.toString().contains("EXPLICIT", ignoreCase = true)
        return Track(
            id = "${idPrefix}track:$videoId",
            title = title,
            artist = artist,
            album = album,
            durationMs = duration,
            artworkUrl = artwork,
            streamUrl = null,
            source = MusicSourceId.YOUTUBE_MUSIC,
            artistId = artistRun?.browseId()?.let { "${idPrefix}artist:$it" },
            albumId = albumId,
            genre = "Online catalog",
            explicit = explicit,
        )
    }

    private fun parsePlaylistPanelVideo(renderer: JsonObject): Track? {
        val videoId = renderer.str("videoId")
            ?: renderer.findAll("watchEndpoint").firstNotNullOfOrNull { it.str("videoId") }
            ?: return null
        val title = renderer.obj("title")?.let { title ->
            title.str("simpleText")
                ?: title.textRuns().joinToString("") { it.str("text") ?: "" }.takeIf { it.isNotBlank() }
        } ?: return null
        val byline = renderer.obj("longBylineText")?.textRuns()
            ?: renderer.obj("shortBylineText")?.textRuns()
            ?: emptyList()
        val artistRun = byline.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST" }
        val artist = artistRun?.str("text")
            ?: byline.joinToString("") { it.str("text") ?: "" }
                .substringBefore("•")
                .trim()
                .takeIf { it.isNotBlank() }
            ?: "Unknown artist"
        val albumRun = byline.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ALBUM" }
        return Track(
            id = "${idPrefix}track:$videoId",
            title = title,
            artist = artist,
            album = albumRun?.str("text") ?: title,
            durationMs = durationFromRenderer(renderer),
            artworkUrl = renderer.thumbnailUrl(),
            streamUrl = null,
            source = MusicSourceId.YOUTUBE_MUSIC,
            artistId = artistRun?.browseId()?.let { "${idPrefix}artist:$it" },
            albumId = albumRun?.browseId()?.let { "${idPrefix}album:$it" },
            genre = "Online catalog",
        )
    }

    private fun parseAlbum(renderer: JsonObject): Album? {
        val title = renderer.flexRuns(0).firstOrNull()?.str("text")?.takeIf { it.isNotBlank() } ?: return null
        val runs = renderer.flexRuns(1)
        val artistRun = runs.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST" }
        val artist = artistRun?.str("text")
            ?: runs.mapNotNull { it.str("text") }.firstOrNull { it != "Album" && it != " • " && it.isNotBlank() }
            ?: "Unknown artist"
        val year = runs.mapNotNull { it.str("text")?.toIntOrNull() }.firstOrNull { it in 1900..2100 }
        val albumBrowseId = renderer.findAll("browseEndpoint")
            .firstOrNull { endpoint ->
                endpoint.obj("browseEndpointContextSupportedConfigs")
                    ?.obj("browseEndpointContextMusicConfig")
                    ?.str("pageType") == "MUSIC_PAGE_TYPE_ALBUM"
            }
            ?.str("browseId")
            ?: renderer.findAll("browseEndpoint")
                .firstOrNull { it.str("browseId")?.startsWith("MPRE") == true }
                ?.str("browseId")
        val playlistId = renderer.findAll("watchPlaylistEndpoint")
            .firstNotNullOfOrNull { endpoint ->
                endpoint.str("playlistId")?.takeIf { it.startsWith("OLAK5uy_") || it.startsWith("RD") }
            }
        val key = albumBrowseId ?: playlistId ?: return null
        return Album(
            id = "${idPrefix}album:$key",
            title = title,
            artist = artist,
            artworkUrl = renderer.thumbnailUrl(),
            year = year,
            trackCount = 0,
            genre = "Online catalog",
            artistId = artistRun?.browseId()?.let { "${idPrefix}artist:$it" },
            source = MusicSourceId.YOUTUBE_MUSIC,
        )
    }

    private fun parseAlbumCard(renderer: JsonObject, artistFallback: String? = null): Album? {
        val title = renderer.obj("title")?.firstText() ?: return null
        val browseId = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId") ?: return null
        if (!browseId.startsWith("MPRE") && !browseId.startsWith("OLAK5uy_")) return null
        val subtitleRuns = renderer.obj("subtitle")?.textRuns() ?: emptyList()
        val artistRun = subtitleRuns.firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST" }
        val year = subtitleRuns.mapNotNull { it.str("text")?.toIntOrNull() }.firstOrNull { it in 1900..2100 }
        return Album(
            id = "${idPrefix}album:$browseId",
            title = title,
            artist = artistRun?.str("text") ?: subtitleRuns.firstOrNull { run ->
                val text = run.str("text") ?: ""
                text.isNotBlank() && text != " • " && text.toIntOrNull() == null
            }?.str("text") ?: artistFallback ?: "Unknown artist",
            artworkUrl = renderer.obj("thumbnail")?.thumbnailUrl(),
            year = year,
            genre = "Online catalog",
            artistId = artistRun?.browseId()?.let { "${idPrefix}artist:$it" },
            source = MusicSourceId.YOUTUBE_MUSIC,
        )
    }

    private fun parseOfficialMix(renderer: JsonObject): Album? {
        val title = renderer.obj("title")?.firstText()?.takeIf { it.isNotBlank() } ?: return null
        val browse = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")
        val pageType = browse
            ?.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.str("pageType")
        if (pageType != null && pageType != "MUSIC_PAGE_TYPE_PLAYLIST") return null
        val rawId = browse?.str("browseId")?.removePrefix("VL")?.takeIf { it.startsWith("RD") }
            ?: renderer.findAll("watchPlaylistEndpoint")
                .mapNotNull { endpoint -> endpoint.str("playlistId") }
                .firstOrNull { it.startsWith("RD") }
            ?: return null
        val lineup = renderer.obj("subtitle")?.firstText().orEmpty()
        return Album(
            id = "${idPrefix}playlist:$rawId",
            title = title,
            artist = lineup.ifBlank { "YouTube Music" },
            artworkUrl = renderer.thumbnailUrl(),
            trackCount = 0,
            genre = "Official YouTube Music mix",
            source = MusicSourceId.YOUTUBE_MUSIC,
            isPlaylist = true,
        )
    }

    private fun parsePlaylist(renderer: JsonObject): Album? {
        val title = renderer.flexRuns(0).firstOrNull()?.str("text")?.takeIf { it.isNotBlank() }
            ?: renderer.obj("title")?.firstText()
            ?: return null
        val browseIds = renderer.findAll("browseEndpoint")
            .mapNotNull { endpoint ->
                endpoint.str("browseId")?.takeIf { id ->
                    id.startsWith("VL") && endpoint
                        .obj("browseEndpointContextSupportedConfigs")
                        ?.obj("browseEndpointContextMusicConfig")
                        ?.str("pageType") == "MUSIC_PAGE_TYPE_PLAYLIST"
                }
            }
            .toList()
        val browseId = browseIds.firstOrNull()
            ?: renderer.findAll("browseEndpoint")
                .mapNotNull { it.str("browseId") }
                .firstOrNull { it.startsWith("VL") }
            ?: renderer.findAll("watchPlaylistEndpoint")
                .mapNotNull { it.str("playlistId") }
                .firstOrNull()
            ?: return null
        val key = browseId.removePrefix("VL")
        if (key.isBlank()) return null
        val runs = renderer.flexRuns(1)
        val ownerRun = runs.firstOrNull { run ->
            run.browsePageType() == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                run.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST"
        }
        val owner = ownerRun?.str("text")
            ?: runs.mapNotNull { it.str("text") }.firstOrNull { text ->
                text.isNotBlank() && text != " • " && text != "Playlist" &&
                    text.toIntOrNull() == null && !text.contains("song", ignoreCase = true)
            }
            ?: "Online catalog"
        val count = runs.mapNotNull { it.str("text") }
            .firstNotNullOfOrNull { text ->
                Regex("(\\d+)\\s+songs?", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            } ?: 0
        return Album(
            id = "${idPrefix}playlist:$key",
            title = title,
            artist = owner,
            artworkUrl = renderer.thumbnailUrl(),
            trackCount = count,
            genre = "Online playlist",
            source = MusicSourceId.YOUTUBE_MUSIC,
            isPlaylist = true,
        )
    }

    private fun parseArtist(renderer: JsonObject): Artist? {
        val name = renderer.flexRuns(0).firstOrNull()?.str("text")?.takeIf { it.isNotBlank() } ?: return null
        val browseId = renderer.obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")
            ?: renderer.findAll("browseEndpoint").firstOrNull { it.browsePageType() == "MUSIC_PAGE_TYPE_ARTIST" }?.str("browseId")
            ?: return null
        return Artist(
            id = "${idPrefix}artist:$browseId",
            name = name,
            imageUrl = renderer.thumbnailUrl(),
            genre = "Online catalog",
            source = MusicSourceId.YOUTUBE_MUSIC,
        )
    }

    // ------------------------------------------------------------- JSON helpers

    private fun JsonObject.obj(key: String): JsonObject? = (this[key] as? JsonObject)
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.textRuns(): List<JsonObject> {
        val direct = this["runs"] as? JsonArray
        if (direct != null) return direct.mapNotNull { it as? JsonObject }
        val nested = obj("text")?.let { it["runs"] as? JsonArray }
        return nested?.mapNotNull { it as? JsonObject } ?: emptyList()
    }

    private fun JsonObject.firstText(): String? =
        textRuns().joinToString("") { it.str("text") ?: "" }.takeIf { it.isNotBlank() }
            ?: str("simpleText")

    private fun JsonObject.flexRuns(index: Int): List<JsonObject> {
        val columns = this["flexColumns"] as? JsonArray ?: return emptyList()
        val column = columns.getOrNull(index) as? JsonObject ?: return emptyList()
        return column.obj("musicResponsiveListItemFlexColumnRenderer")?.textRuns() ?: emptyList()
    }

    /** Album and playlist rows put the length in a fixed column, not the flexible metadata column. */
    private fun JsonObject.fixedColumnTexts(): List<String> {
        val columns = this["fixedColumns"] as? JsonArray ?: return emptyList()
        return columns.mapNotNull { it as? JsonObject }
            .mapNotNull { column -> column.obj("musicResponsiveListItemFixedColumnRenderer")?.firstText() }
            .flatMap { text -> text.split('•', '/').map(String::trim) }
            .filter { it.isNotBlank() }
    }

    private fun JsonObject.browseId(): String? =
        obj("navigationEndpoint")?.obj("browseEndpoint")?.str("browseId")

    private fun JsonObject.browsePageType(): String? =
        obj("navigationEndpoint")?.obj("browseEndpoint")
            ?.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.str("pageType")

    private fun JsonObject.findVideoId(): String? =
        obj("navigationEndpoint")?.obj("watchEndpoint")?.str("videoId")
            ?: findAll("watchEndpoint").firstNotNullOfOrNull { it.str("videoId") }

    /** YouTube serves a video's own poster at a predictable URL. */
    private fun videoArtworkUrl(videoId: String): String? =
        videoId.takeIf { it.isNotBlank() }?.let { "https://i.ytimg.com/vi/$it/maxresdefault.jpg" }

    private fun JsonObject.thumbnailUrl(): String? {
        val thumbnail = obj("thumbnail")
        val thumbnailRenderer = obj("thumbnailRenderer")
        val thumbs = (this["thumbnails"] as? JsonArray)
            ?: thumbnail?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.let { it["thumbnails"] as? JsonArray }
            ?: thumbnailRenderer?.obj("musicThumbnailRenderer")?.obj("thumbnail")?.let { it["thumbnails"] as? JsonArray }
            ?: thumbnail?.let { it["thumbnails"] as? JsonArray }
            ?: thumbnailRenderer?.let { it["thumbnails"] as? JsonArray }
            ?: obj("musicThumbnailRenderer")?.obj("thumbnail")?.let { it["thumbnails"] as? JsonArray }
            ?: return null
        val best = thumbs.mapNotNull { it as? JsonObject }
            .maxByOrNull { it.str("width")?.toIntOrNull() ?: 0 }
            ?: return null
        return best.str("url")?.let(::highResolutionArtworkUrl)
    }

    private fun parseClock(text: String?): Long {
        val parts = text?.trim()?.split(':') ?: return 0
        if (parts.size !in 2..3) return 0
        val numbers = parts.map { it.toLongOrNull() ?: return 0 }
        return when (numbers.size) {
            2 -> numbers[0] * 60_000 + numbers[1] * 1000
            else -> numbers[0] * 3_600_000 + numbers[1] * 60_000 + numbers[2] * 1000
        }
    }

    private fun JsonElement.findAll(key: String): Sequence<JsonObject> = sequence {
        suspend fun SequenceScope<JsonObject>.visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    (element[key] as? JsonObject)?.let { yield(it) }
                    element.values.forEach { visit(it) }
                }
                is JsonArray -> element.forEach { visit(it) }
                else -> Unit
            }
        }
        visit(this@findAll)
    }

    companion object {
        private const val MAX_STREAM_CACHE = 64
        private const val MAX_DURATION_LOOKUPS = 60
        private const val STREAM_EXPIRY_SAFETY_MS = 30_000L
        private const val DEFAULT_STREAM_TTL_MS = 10L * 60L * 1_000L
        private val HEADER_TYPE_WORDS = setOf("album", "single", "ep", "playlist", "song", "video")

        private const val SONG_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="
        private const val ALBUM_PARAMS = "EgWKAQIYAWoKEAkQBRAKEAMQBA=="
        private const val ARTIST_PARAMS = "EgWKAQIgAWoKEAkQBRAKEAMQBA=="
        private const val PLAYLIST_PARAMS = "EgWKAQIoAWoKEAkQChAFEAMQBA=="
    }
}

/** Free-account audio-only itags, in the required preference order. */
internal val FREE_AUDIO_ITAGS = listOf(251, 140, 250, 249, 139)
private val OPUS_ITAGS = setOf(251, 250, 249)

/**
 * True only for the free audio-only formats Revibe deliberately selects.
 * Premium-only formats (for example 141) are rejected even if the extractor
 * happens to return one, so the player never depends on an account tier.
 */
fun isFreeAudioStream(stream: ExtractedStream): Boolean {
    if (stream.sabrBootstrap != null) return false
    if (stream.audioUrl.isBlank()) return false
    return isFreeAudioStream(
        itag = stream.itag,
        mimeType = stream.mimeType,
        codecs = stream.codecs,
    )
}

fun isFreeAudioStream(itag: Int, mimeType: String?, codecs: String?): Boolean {
    val index = FREE_AUDIO_ITAGS.indexOf(itag)
    if (index < 0) return false
    val mime = mimeType?.lowercase() ?: return false
    val codec = codecs?.lowercase().orEmpty()
    return if (itag in OPUS_ITAGS) {
        mime.startsWith("audio/webm") && (codec.isEmpty() || codec.contains("opus"))
    } else {
        mime.startsWith("audio/mp4") && (codec.isEmpty() || codec.contains("mp4a"))
    }
}

/** True only for the progressive MP4/AAC streams the resolver can use as a fallback. */
fun isProgressiveAacCompatible(stream: ExtractedStream): Boolean =
    isProgressiveAacCompatible(
        mimeType = stream.mimeType,
        codecs = stream.codecs,
        hasSabrBootstrap = stream.sabrBootstrap != null,
        url = stream.audioUrl,
    )

fun isProgressiveAacCompatible(
    mimeType: String?,
    codecs: String?,
    hasSabrBootstrap: Boolean,
    url: String,
): Boolean {
    if (hasSabrBootstrap) return false
    if (url.isBlank()) return false
    val mime = mimeType?.lowercase() ?: return false
    val codec = codecs?.lowercase().orEmpty()
    if (mime.contains("webm") || codec.contains("opus") || codec.contains("vorbis")) return false
    if (mime.contains("mpegurl") || url.contains(".m3u8")) return false
    if (mime == "video/mp4" || mime == "audio/mp4" || mime == "audio/m4a") {
        return codec.isEmpty() || codec.contains("mp4a") || mime.startsWith("audio/")
    }
    return false
}
