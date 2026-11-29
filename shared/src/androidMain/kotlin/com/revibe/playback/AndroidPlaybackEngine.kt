package com.revibe.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.revibe.model.Track
import java.io.File

/**
 * Native Android audio output. ExoPlayer handles buffering, seeking and the
 * platform decoders (Opus in WebM and AAC in MP4 are both native); the shared
 * PlayerController still owns every queue decision.
 *
 * The player is configured for long-form audio rather than video defaults:
 * a network wake lock keeps playback alive with the screen off, the load
 * control keeps a deep buffer instead of the multi-second video profile, and
 * every resolved stream is read through a bounded on-disk cache so replays and
 * re-seeks do not touch the network again.
 *
 * All player access is posted to the main looper because ExoPlayer is
 * single-threaded. State callbacks reach the controller on the main thread.
 */
class AndroidPlaybackEngine(context: Context) : PlaybackEngine, Player.Listener {

    private val main = Handler(Looper.getMainLooper())
    private var listener: PlaybackEngine.Listener? = null
    private var released = false

    /** Set by the graph so a load can carry title, artist and artwork into the session. */
    var trackProvider: (() -> Track?)? = null

    private val appContext = context.applicationContext

    /**
     * Cache keys are stable per song and audio format, not per signed URL: the
     * CDN signature expires, so keying by URL would never produce a cache hit.
     */
    @Volatile
    private var pendingCacheKey: String? = null

    private val mediaCache: SimpleCache by lazy {
        SimpleCache(
            File(appContext.cacheDir, "audio-cache"),
            LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
            StandaloneDatabaseProvider(appContext),
        )
    }

    private val cacheDataSourceFactory: CacheDataSource.Factory by lazy {
        CacheDataSource.Factory()
            .setCache(mediaCache)
            .setUpstreamDataSourceFactory(
                DefaultHttpDataSource.Factory()
                    .setUserAgent(USER_AGENT)
                    .setConnectTimeoutMs(15_000)
                    .setReadTimeoutMs(15_000)
                    .setAllowCrossProtocolRedirects(true),
            )
            // A stale or partial entry must never block a stream that still plays.
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory { dataSpec -> pendingCacheKey ?: dataSpec.uri.toString() }
    }

    /**
     * Audio profile: 15 s before playback stalls, 45 s ceiling, a 4 MiB byte
     * budget and a 30 s back-buffer so replay/rewind stays off the network.
     */
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(15_000, 45_000, 2_000, 4_000)
        .setTargetBufferBytes(4 * 1024 * 1024)
        .setPrioritizeTimeOverSizeThresholds(true)
        .setBackBuffer(30_000, true)
        .build()

    val player: ExoPlayer = ExoPlayer.Builder(appContext)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(cacheDataSourceFactory))
        .build()
        .apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            setHandleAudioBecomingNoisy(true)
            // Keeps Wi-Fi up while the screen is off; playback is a foreground service.
            setWakeMode(C.WAKE_MODE_NETWORK)
            setSeekBackIncrementMs(10_000)
            setSeekForwardIncrementMs(30_000)
            addListener(this@AndroidPlaybackEngine)
        }

    private val progressTick = object : Runnable {
        override fun run() {
            if (released) return
            val position = player.currentPosition
            if (position >= 0) listener?.onProgress(position)
            if (player.isPlaying) main.postDelayed(this, 500)
        }
    }

    override fun setListener(listener: PlaybackEngine.Listener) {
        this.listener = listener
    }

    override fun load(uri: String, autoPlay: Boolean) = onMain {
        if (released) return@onMain
        val track = trackProvider?.invoke()
        val metadata = MediaMetadata.Builder().apply {
            track?.let {
                setTitle(it.title)
                setArtist(it.artist)
                setAlbumTitle(it.album)
                setAlbumArtist(it.artist)
                setTrackNumber(it.trackNumber)
                setGenre(it.genre)
                setArtworkUri(it.artworkUrl?.takeIf { url -> url.startsWith("http") }?.let(Uri::parse))
                if (it.isLocal) setArtworkUri(it.artworkUrl?.let(Uri::parse))
            }
        }.build()
        pendingCacheKey = cacheKeyFor(track, uri)
        // Free-account format evidence for device QA: 251/250/249 are Opus, 140/139 AAC.
        android.util.Log.i(
            "RevibePlayback",
            "load id=${track?.id} itag=${runCatching { Uri.parse(uri).getQueryParameter("itag") }.getOrNull()} " +
                "cacheKey=$pendingCacheKey",
        )
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMediaId(track?.id ?: uri)
            .setMediaMetadata(metadata)
            .build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = autoPlay
        main.removeCallbacks(progressTick)
        main.postDelayed(progressTick, 500)
    }

    override fun play() = onMain {
        if (!released && player.playbackState == Player.STATE_IDLE) player.prepare()
        if (!released) player.play()
    }

    override fun pause() = onMain { if (!released) player.pause() }

    override fun seekTo(positionMs: Long) = onMain {
        if (!released) player.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun setVolume(volume: Float) = onMain {
        if (!released) player.volume = volume.coerceIn(0f, 1f)
    }

    override fun stop() = onMain {
        if (!released) {
            player.stop()
            player.clearMediaItems()
        }
    }

    override fun release() = onMain {
        released = true
        main.removeCallbacks(progressTick)
        player.removeListener(this)
        player.release()
    }

    /** Song id plus the chosen audio itag, so switching formats re-fetches. */
    private fun cacheKeyFor(track: Track?, uri: String): String? {
        val id = track?.id?.takeIf { it.isNotBlank() } ?: return null
        val itag = runCatching {
            Uri.parse(uri).getQueryParameter("itag")
        }.getOrNull()
        return if (itag.isNullOrBlank()) id else "$id|$itag"
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    // --------------------------------------------------------------- callbacks

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (released) return
        when (playbackState) {
            Player.STATE_BUFFERING -> listener?.onBuffering(true)
            Player.STATE_READY -> {
                listener?.onReady(player.duration.coerceAtLeast(0))
                listener?.onPlayingChanged(player.isPlaying)
                if (player.isPlaying) {
                    main.removeCallbacks(progressTick)
                    main.postDelayed(progressTick, 500)
                }
            }
            Player.STATE_ENDED -> {
                listener?.onProgress(player.duration.coerceAtLeast(0))
                listener?.onEnded()
            }
            Player.STATE_IDLE -> listener?.onPlayingChanged(false)
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (released) return
        listener?.onPlayingChanged(isPlaying)
        if (isPlaying) {
            main.removeCallbacks(progressTick)
            main.postDelayed(progressTick, 500)
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (released) return
        listener?.onError(error.localizedMessage ?: "Playback failed.")
    }

    private companion object {
        const val CACHE_BYTES = 256L * 1024 * 1024
        const val USER_AGENT = "Revibe/Android"
    }
}
