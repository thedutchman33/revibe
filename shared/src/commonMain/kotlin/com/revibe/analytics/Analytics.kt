package com.revibe.analytics

/**
 * Platform-neutral analytics and crash-reporting seam. The Android app supplies
 * the Firebase-backed implementation; desktop and every other target use
 * [NoOpAnalytics], so no Firebase type ever reaches shared or desktop code.
 *
 * Never pass emails, passwords, access tokens, raw search queries, track titles
 * or other user content through this interface. Callers send aggregate values,
 * enum-like categories and durations only.
 */
interface Analytics {
    fun logEvent(name: String, parameters: Map<String, Any> = emptyMap())
    fun logScreenView(screenName: String, screenClass: String = "RevibeScreen")
    fun recordNonFatal(error: Throwable, context: Map<String, String> = emptyMap())
}

/** Default implementation for platforms and tests without an analytics backend. */
object NoOpAnalytics : Analytics {
    override fun logEvent(name: String, parameters: Map<String, Any>) = Unit
    override fun logScreenView(screenName: String, screenClass: String) = Unit
    override fun recordNonFatal(error: Throwable, context: Map<String, String>) = Unit
}

/** Event names shown in Firebase Analytics and DebugView. */
object AnalyticsEvents {
    const val APP_LAUNCH = "app_launch"
    const val SCREEN_VIEW = "screen_view"
    const val PLAYBACK_STARTED = "playback_started"
    const val PLAYBACK_COMPLETED = "playback_completed"
    const val PLAYBACK_SKIPPED = "playback_skipped"
    const val PLAYBACK_ERROR = "playback_error"
    const val SEARCH_PERFORMED = "search_performed"
    const val TRACK_LIKED = "track_liked"
    const val PLAYLIST_CREATED = "playlist_created"
    const val TRACK_ADDED_TO_PLAYLIST = "track_added_to_playlist"
}

/**
 * Parameter names. All values are numbers or short category strings; Firebase
 * automatically attaches app version, OS version and device model to each event.
 */
object AnalyticsParams {
    const val LAUNCH_COUNT = "launch_count"
    const val IS_RETURNING_USER = "is_returning_user"
    const val SCREEN_NAME = "screen_name"
    const val PLAYBACK_SOURCE = "playback_source"
    const val CONTENT_TYPE = "content_type"
    const val DURATION_MS = "duration_ms"
    const val LISTENED_MS = "listened_ms"
    const val POSITION_MS = "position_ms"
    const val QUEUE_SIZE = "queue_size"
    const val SHUFFLE_ENABLED = "shuffle_enabled"
    const val ERROR_CATEGORY = "error_category"
    const val RESULT_COUNT = "result_count"
    const val LIKED = "liked"
    const val PLAYLIST_SOURCE = "playlist_source"
    const val TRACK_COUNT = "track_count"
}

/** Stable, non-identifying categories used for playback and playlist sources. */
object AnalyticsSources {
    const val SEARCH = "search"
    const val HOME = "home"
    const val ALBUM = "album"
    const val PLAYLIST = "playlist"
    const val ARTIST = "artist"
    const val LIKED_SONGS = "liked_songs"
    const val LOCAL_FILES = "local_files"
    const val DEVELOPER_CHOICE = "developer_choice"
    const val RECENTLY_PLAYED = "recently_played"
    const val QUEUE = "queue"
    const val AUTOPLAY = "autoplay"
    const val SESSION_RESTORE = "session_restore"
    const val OTHER = "other"
    const val UNKNOWN = "unknown"
    const val USER = "user"
    const val CATALOG_PLAYLIST = "catalog_playlist"
    const val YOUTUBE_IMPORT = "youtube_import"
    const val SAVED_QUEUE = "saved_queue"
}

/** Content categories that avoid sending titles, artists or provider ids. */
object AnalyticsContent {
    const val TRACK = "track"
    const val LOCAL_FILE = "local_file"
}

fun Analytics.trackPlaybackStarted(
    source: String,
    contentType: String,
    durationMs: Long,
    queueSize: Int,
    shuffle: Boolean,
) = logEvent(
    AnalyticsEvents.PLAYBACK_STARTED,
    mapOf(
        AnalyticsParams.PLAYBACK_SOURCE to source,
        AnalyticsParams.CONTENT_TYPE to contentType,
        AnalyticsParams.DURATION_MS to durationMs,
        AnalyticsParams.QUEUE_SIZE to queueSize,
        AnalyticsParams.SHUFFLE_ENABLED to if (shuffle) 1 else 0,
    ),
)

fun Analytics.trackPlaybackCompleted(
    source: String,
    contentType: String,
    durationMs: Long,
    listenedMs: Long,
) = logEvent(
    AnalyticsEvents.PLAYBACK_COMPLETED,
    mapOf(
        AnalyticsParams.PLAYBACK_SOURCE to source,
        AnalyticsParams.CONTENT_TYPE to contentType,
        AnalyticsParams.DURATION_MS to durationMs,
        AnalyticsParams.LISTENED_MS to listenedMs,
    ),
)

fun Analytics.trackPlaybackSkipped(
    source: String,
    contentType: String,
    positionMs: Long,
    durationMs: Long,
    listenedMs: Long,
) = logEvent(
    AnalyticsEvents.PLAYBACK_SKIPPED,
    mapOf(
        AnalyticsParams.PLAYBACK_SOURCE to source,
        AnalyticsParams.CONTENT_TYPE to contentType,
        AnalyticsParams.POSITION_MS to positionMs,
        AnalyticsParams.DURATION_MS to durationMs,
        AnalyticsParams.LISTENED_MS to listenedMs,
    ),
)

fun Analytics.trackPlaybackError(
    source: String,
    contentType: String,
    errorCategory: String,
) = logEvent(
    AnalyticsEvents.PLAYBACK_ERROR,
    mapOf(
        AnalyticsParams.PLAYBACK_SOURCE to source,
        AnalyticsParams.CONTENT_TYPE to contentType,
        AnalyticsParams.ERROR_CATEGORY to errorCategory,
    ),
)

fun Analytics.trackSearchPerformed(resultCount: Int) = logEvent(
    AnalyticsEvents.SEARCH_PERFORMED,
    mapOf(AnalyticsParams.RESULT_COUNT to resultCount),
)

fun Analytics.trackTrackLiked(liked: Boolean) = logEvent(
    AnalyticsEvents.TRACK_LIKED,
    mapOf(
        AnalyticsParams.LIKED to if (liked) 1 else 0,
        AnalyticsParams.CONTENT_TYPE to AnalyticsContent.TRACK,
    ),
)

fun Analytics.trackPlaylistCreated(source: String, trackCount: Int) = logEvent(
    AnalyticsEvents.PLAYLIST_CREATED,
    mapOf(
        AnalyticsParams.PLAYLIST_SOURCE to source,
        AnalyticsParams.TRACK_COUNT to trackCount,
    ),
)

fun Analytics.trackTrackAddedToPlaylist(contentType: String = AnalyticsContent.TRACK) = logEvent(
    AnalyticsEvents.TRACK_ADDED_TO_PLAYLIST,
    mapOf(AnalyticsParams.CONTENT_TYPE to contentType),
)
