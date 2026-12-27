package com.revibe.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.revibe.model.Track
import java.io.File
import java.io.IOException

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
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    // Media3's built-in focus handler pauses for every transient loss. Several
    // Oppo/Realme/Xiaomi ROMs revoke focus just before the screen turns off and
    // return it on wake, which turns a lock into a stop-and-resume cycle. Own
    // focus here instead, and separate that OEM event from calls and from
    // another app genuinely taking audio.
    private var hasAudioFocus = false
    private var focusRequested = false
    private var pausedByFocus = false
    private var resumeOnFocusGain = false
    private var pausedByFocusAt = 0L
    private var playRequested = false
    private var pendingFocusPause: Runnable? = null
    private var pendingFocusRecovery: Runnable? = null
    private var volumeBeforeDuck: Float? = null

    private val focusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(::onAudioFocusChange, main)
            .build()
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            main.post { onScreenStateChanged(intent.action) }
        }
    }

    /**
     * Source errors while the screen is off are usually transient: the phone
     * drops Wi-Fi/mobile data for a moment and ExoPlayer gives up immediately.
     * Keep the session instead of surfacing an error, wait for connectivity,
     * and retry the same source; a manual play or a new load cancels this.
     */
    private var recoveryAttempt = 0
    private var lastRecoveryError: String? = null
    private var recoveryRunnable: Runnable? = null
    private var recoveryTimeout: Runnable? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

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

    override val keepPlayingAcrossLoads: Boolean = true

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
                /* handleAudioFocus = */ false,
            )
            setHandleAudioBecomingNoisy(true)
            // Revibe streams every remote track, so the network wake mode is the
            // relevant one here: it keeps Wi-Fi alive under the playback service
            // with the screen off. BitChord's local mode covers direct/USB output.
            setWakeMode(C.WAKE_MODE_NETWORK)
            setSeekBackIncrementMs(10_000)
            setSeekForwardIncrementMs(30_000)
            addListener(this@AndroidPlaybackEngine)
        }

    init {
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure { android.util.Log.w(TAG, "Could not observe screen state", it) }
        Log.i(TAG, "player configured wake=${C.WAKE_MODE_NETWORK} focus=engine-owned")
    }

    private val progressTick = object : Runnable {
        override fun run() {
            if (released) return
            val position = player.currentPosition
            if (position >= 0) listener?.onProgress(position)
            // 10 Hz like the desktop engine: lyrics must not lag the audio by
            // up to half a second when a line boundary passes.
            if (player.isPlaying) main.postDelayed(this, 100)
        }
    }

    override fun setListener(listener: PlaybackEngine.Listener) {
        this.listener = listener
    }

    override fun load(uri: String, autoPlay: Boolean) = onMain {
        if (released) return@onMain
        resetRecovery()
        cancelPendingFocusRecovery()
        playRequested = autoPlay
        val focusGranted = if (autoPlay) requestAudioFocus("load autoplay") else hasAudioFocus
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
        player.playWhenReady = autoPlay && focusGranted
        if (autoPlay && !focusGranted) markFocusPaused("autoplay focus denied", resume = true)
        Log.i(
            TAG,
            "load autoPlay=$autoPlay focus=$focusGranted state=${stateName(player.playbackState)} " +
                "pwr=${player.playWhenReady} pos=${player.currentPosition}",
        )
        main.removeCallbacks(progressTick)
        main.postDelayed(progressTick, 500)
    }

    override fun play() = onMain {
        if (released) return@onMain
        playRequested = true
        cancelPendingFocusRecovery()
        if (!requestAudioFocus("play")) {
            if (player.playWhenReady) player.pause()
            markFocusPaused("play focus denied", resume = true)
            return@onMain
        }
        resetRecovery()
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        pausedByFocus = false
        resumeOnFocusGain = false
        player.play()
    }

    override fun pause() = onMain {
        if (released) return@onMain
        playRequested = false
        pausedByFocus = false
        resumeOnFocusGain = false
        cancelPendingFocusPause()
        cancelPendingFocusRecovery()
        player.pause()
        abandonAudioFocus("user pause")
    }

    override fun seekTo(positionMs: Long) = onMain {
        if (!released) player.seekTo(positionMs.coerceAtLeast(0))
    }

    override fun setVolume(volume: Float) = onMain {
        if (released) return@onMain
        val normalized = volume.coerceIn(0f, 1f)
        if (volumeBeforeDuck != null) volumeBeforeDuck = normalized
        player.volume = if (volumeBeforeDuck != null) normalized * DUCK_FRACTION else normalized
    }

    override fun stop() = onMain {
        if (!released) {
            playRequested = false
            pausedByFocus = false
            cancelPendingFocusPause()
            cancelPendingFocusRecovery()
            resetRecovery()
            player.stop()
            player.clearMediaItems()
            abandonAudioFocus("stop")
        }
    }

    override fun release() = onMain {
        released = true
        playRequested = false
        cancelPendingFocusPause()
        cancelPendingFocusRecovery()
        resetRecovery()
        main.removeCallbacks(progressTick)
        runCatching { appContext.unregisterReceiver(screenReceiver) }
        player.removeListener(this)
        player.release()
        abandonAudioFocus("release")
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
        Log.i(
            TAG,
            "state=${stateName(playbackState)} pwr=${player.playWhenReady} focus=$hasAudioFocus " +
                "interactive=${powerManager.isInteractive} pos=${player.currentPosition}",
        )
        when (playbackState) {
            Player.STATE_BUFFERING -> listener?.onBuffering(true)
            Player.STATE_READY -> {
                resetRecovery()
                listener?.onReady(player.duration.coerceAtLeast(0))
                listener?.onPlayingChanged(player.isPlaying)
                if (player.isPlaying) {
                    main.removeCallbacks(progressTick)
                    main.postDelayed(progressTick, 100)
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
        Log.i(
            TAG,
            "isPlaying=$isPlaying pwr=${player.playWhenReady} focus=$hasAudioFocus " +
                "focusPaused=$pausedByFocus pos=${player.currentPosition}",
        )
        listener?.onPlayingChanged(isPlaying)
        if (isPlaying) {
            main.removeCallbacks(progressTick)
            main.postDelayed(progressTick, 500)
        } else if (!player.playWhenReady && !pausedByFocus) {
            // Becoming-noisy and system-driven pauses land here; do not keep a
            // focus request that would suppress another app's audio.
            abandonAudioFocus("player paused")
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (released) return
        Log.e(TAG, "player error ${error.errorCodeName}: ${error.message}", error)
        if (isTransientSourceError(error) && recoverFrom(error)) return
        resetRecovery()
        listener?.onError(error.localizedMessage ?: "Playback failed.")
    }

    /** HTTP/network failures arrive wrapped as IOExceptions (airplane mode, Wi-Fi sleep). */
    private fun isTransientSourceError(error: PlaybackException): Boolean {
        var cause: Throwable? = error.cause
        while (cause != null) {
            if (cause is HttpDataSource.InvalidResponseCodeException) {
                val code = cause.responseCode
                // A 403/404 is an expired or dead media URL, not a network blip;
                // let the controller force a fresh resolve instead of waiting.
                if (code in 400..499 && code != 408 && code != 429) return false
            }
            cause = cause.cause
        }
        if (error.cause is IOException) return true
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            -> true
            else -> false
        }
    }

    private fun recoverFrom(error: PlaybackException): Boolean {
        if (recoveryAttempt >= MAX_RECOVERY_ATTEMPTS) return false
        if (recoveryAttempt == 0) scheduleRecoveryTimeout()
        recoveryAttempt++
        lastRecoveryError = error.localizedMessage ?: "Playback failed."
        android.util.Log.w(
            "RevibePlayback",
            "source error ${error.errorCodeName}; recovery $recoveryAttempt/$MAX_RECOVERY_ATTEMPTS",
            error,
        )
        listener?.onBuffering(true)
        if (hasInternet()) {
            scheduleRecoveryAttempt()
        } else {
            waitForNetwork()
        }
        return true
    }

    // ------------------------------------------------------------ audio focus

    private fun requestAudioFocus(reason: String): Boolean {
        if (released) return false
        val result = audioManager.requestAudioFocus(focusRequest)
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (result != AudioManager.AUDIOFOCUS_REQUEST_FAILED) focusRequested = true
        Log.i(
            TAG,
            "focus request ($reason)=${focusResultName(result)} mode=${audioModeName()} " +
                "interactive=${powerManager.isInteractive} pwr=${player.playWhenReady}",
        )
        return hasAudioFocus
    }

    private fun abandonAudioFocus(reason: String) {
        // A transient loss leaves hasAudioFocus=false while the request is still
        // registered. Track the request separately so a user pause can always
        // abandon it and a later GAIN cannot arrive for a paused player.
        if (!focusRequested) return
        val result = audioManager.abandonAudioFocusRequest(focusRequest)
        hasAudioFocus = false
        focusRequested = false
        Log.i(TAG, "focus abandon ($reason)=${focusResultName(result)} mode=${audioModeName()}")
    }

    private fun onAudioFocusChange(change: Int) {
        if (released) return
        val interactive = powerManager.isInteractive
        Log.i(
            TAG,
            "focus change=${focusChangeName(change)} mode=${audioModeName()} interactive=$interactive " +
                "pwr=${player.playWhenReady} isPlaying=${player.isPlaying} pos=${player.currentPosition}",
        )
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                cancelPendingFocusPause()
                cancelPendingFocusRecovery()
                restoreDuckedVolume()
                if (pausedByFocus && resumeOnFocusGain) resumeForFocusGain()
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                cancelPendingFocusPause()
                // A real permanent loss (another app, a call) must pause. A
                // later focus gain does not resume it; only the screen-off
                // recovery may retry when nothing else is audible.
                pauseForFocus("permanent loss", resume = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                when {
                    isCommunicationMode() -> {
                        cancelPendingFocusPause()
                        pauseForFocus("transient loss in mode ${audioModeName()}", resume = true)
                    }
                    !interactive -> {
                        // This is the OEM screen-off revocation: there is no call
                        // and nothing else is audible, so keep the stream going.
                        Log.i(TAG, "ignoring OEM screen-off transient focus loss")
                        requestAudioFocus("screen-off transient loss")
                    }
                    else -> scheduleFocusPause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> duckForFocus()
        }
    }

    private fun scheduleFocusPause() {
        cancelPendingFocusPause()
        val runnable = Runnable {
            pendingFocusPause = null
            if (released || pausedByFocus) return@Runnable
            if (!powerManager.isInteractive) {
                Log.i(TAG, "cancelled focus pause because the screen turned off")
                requestAudioFocus("screen-off during focus pause")
                return@Runnable
            }
            if (isCommunicationMode()) {
                pauseForFocus("focus pause in mode ${audioModeName()}", resume = true)
            } else {
                pauseForFocus("transient loss while interactive", resume = true)
            }
        }
        pendingFocusPause = runnable
        main.postDelayed(runnable, FOCUS_PAUSE_DELAY_MS)
    }

    private fun cancelPendingFocusPause() {
        pendingFocusPause?.let(main::removeCallbacks)
        pendingFocusPause = null
    }

    private fun pauseForFocus(reason: String, resume: Boolean) {
        if (!player.playWhenReady) return
        val wasPlaying = player.isPlaying
        pausedByFocus = true
        resumeOnFocusGain = resume
        pausedByFocusAt = SystemClock.elapsedRealtime()
        player.pause()
        Log.i(TAG, "focus pause ($reason) wasPlaying=$wasPlaying pos=${player.currentPosition}")
        scheduleScreenOffFocusRecovery()
    }

    private fun markFocusPaused(reason: String, resume: Boolean) {
        pausedByFocus = true
        resumeOnFocusGain = resume
        pausedByFocusAt = SystemClock.elapsedRealtime()
        Log.i(TAG, "focus pause ($reason) pos=${player.currentPosition}")
        scheduleScreenOffFocusRecovery()
    }

    /**
     * OEM screen-off focus recovery, after Metrolist's ExoPlaybackPlayer: some
     * Realme/Oppo/Samsung/Xiaomi ROMs take audio focus around the screen turning
     * off and do not hand it back, which turns a lock into a permanent pause.
     * After a focus pause or denied focus request, wait 800 ms, then request
     * focus again only if the screen is off, there is no call, and no other app
     * is audible. A real interruption (a call, another app playing) stays paused.
     */
    private fun scheduleScreenOffFocusRecovery() {
        cancelPendingFocusRecovery()
        if (!playRequested) return
        val runnable = Runnable {
            pendingFocusRecovery = null
            if (released || !playRequested || !pausedByFocus || player.playWhenReady) return@Runnable
            if (powerManager.isInteractive || isCommunicationMode() || audioManager.isMusicActive) {
                return@Runnable
            }
            if (requestAudioFocus("screen-off focus recovery")) {
                Log.i(TAG, "screen-off focus recovery resume pos=${player.currentPosition}")
                resumeForFocusGain()
            }
        }
        pendingFocusRecovery = runnable
        main.postDelayed(runnable, SCREEN_OFF_FOCUS_RECOVERY_DELAY_MS)
    }

    private fun cancelPendingFocusRecovery() {
        pendingFocusRecovery?.let(main::removeCallbacks)
        pendingFocusRecovery = null
    }

    private fun resumeForFocusGain() {
        if (!playRequested) return
        pausedByFocus = false
        resumeOnFocusGain = false
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        Log.i(TAG, "resumed after focus gain pos=${player.currentPosition}")
    }

    private fun duckForFocus() {
        if (volumeBeforeDuck == null) volumeBeforeDuck = player.volume
        player.volume = (volumeBeforeDuck ?: player.volume) * DUCK_FRACTION
        Log.i(TAG, "ducked for transient focus, volume=${player.volume}")
    }

    private fun restoreDuckedVolume() {
        val volume = volumeBeforeDuck ?: return
        volumeBeforeDuck = null
        player.volume = volume
        Log.i(TAG, "restored volume after focus, volume=$volume")
    }

    private fun onScreenStateChanged(action: String?) {
        val interactive = powerManager.isInteractive
        Log.i(
            TAG,
            "screen=$action interactive=$interactive focus=$hasAudioFocus " +
                "pwr=${player.playWhenReady} focusPaused=$pausedByFocus mode=${audioModeName()}",
        )
        if (action == Intent.ACTION_SCREEN_OFF) {
            cancelPendingFocusPause()
            if (player.playWhenReady && !hasAudioFocus) {
                requestAudioFocus("screen off")
            }
            // If the ROM sent focus loss just before the screen actually went
            // off, the 800 ms pause may already have run. Resume only that pause,
            // never a pause the user made.
            val justPaused = pausedByFocus &&
                resumeOnFocusGain &&
                SystemClock.elapsedRealtime() - pausedByFocusAt <= SCREEN_OFF_RESUME_WINDOW_MS
            if (justPaused && !isCommunicationMode() && requestAudioFocus("screen off after focus pause")) {
                cancelPendingFocusRecovery()
                resumeForFocusGain()
            }
        }
    }

    private fun isCommunicationMode(): Boolean = when (audioManager.mode) {
        AudioManager.MODE_IN_CALL,
        AudioManager.MODE_IN_COMMUNICATION,
        AudioManager.MODE_RINGTONE,
        -> true
        else -> false
    }

    private fun audioModeName(): String = when (audioManager.mode) {
        AudioManager.MODE_NORMAL -> "NORMAL"
        AudioManager.MODE_RINGTONE -> "RINGTONE"
        AudioManager.MODE_IN_CALL -> "IN_CALL"
        AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
        AudioManager.MODE_CALL_SCREENING -> "CALL_SCREENING"
        else -> audioManager.mode.toString()
    }

    private fun scheduleRecoveryAttempt() {
        recoveryRunnable?.let(main::removeCallbacks)
        val delayMs = RECOVERY_DELAYS_MS[(recoveryAttempt - 1).coerceIn(RECOVERY_DELAYS_MS.indices)]
        val runnable = Runnable {
            recoveryRunnable = null
            if (released || recoveryAttempt == 0) return@Runnable
            if (!hasInternet()) {
                waitForNetwork()
                return@Runnable
            }
            android.util.Log.i("RevibePlayback", "retrying playback after connectivity loss")
            listener?.onBuffering(true)
            player.prepare()
            player.play()
        }
        recoveryRunnable = runnable
        main.postDelayed(runnable, delayMs)
    }

    private fun waitForNetwork() {
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post {
                    if (released || recoveryAttempt == 0) return@post
                    unregisterNetworkCallback()
                    scheduleRecoveryAttempt()
                }
            }
        }
        networkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure {
                networkCallback = null
                scheduleRecoveryAttempt()
            }
    }

    private fun scheduleRecoveryTimeout() {
        if (recoveryTimeout != null) return
        val runnable = Runnable {
            recoveryTimeout = null
            if (released || recoveryAttempt == 0) return@Runnable
            android.util.Log.w("RevibePlayback", "playback recovery timed out")
            val message = lastRecoveryError ?: "Playback failed."
            resetRecovery()
            listener?.onError(message)
        }
        recoveryTimeout = runnable
        main.postDelayed(runnable, RECOVERY_TIMEOUT_MS)
    }

    private fun hasInternet(): Boolean {
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun unregisterNetworkCallback() {
        networkCallback?.let { callback ->
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
    }

    private fun resetRecovery() {
        recoveryAttempt = 0
        lastRecoveryError = null
        recoveryRunnable?.let(main::removeCallbacks)
        recoveryRunnable = null
        recoveryTimeout?.let(main::removeCallbacks)
        recoveryTimeout = null
        unregisterNetworkCallback()
    }

    private fun stateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> state.toString()
    }

    private fun focusResultName(result: Int): String = when (result) {
        AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "GRANTED"
        AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "DELAYED"
        AudioManager.AUDIOFOCUS_REQUEST_FAILED -> "FAILED"
        else -> result.toString()
    }

    private fun focusChangeName(change: Int): String = when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> "GAIN"
        AudioManager.AUDIOFOCUS_LOSS -> "LOSS"
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "LOSS_TRANSIENT"
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "LOSS_TRANSIENT_CAN_DUCK"
        else -> change.toString()
    }

    private companion object {
        const val TAG = "RevibePlayback"
        const val CACHE_BYTES = 256L * 1024 * 1024
        const val USER_AGENT = "Revibe/Android"
        const val MAX_RECOVERY_ATTEMPTS = 20
        const val RECOVERY_TIMEOUT_MS = 5 * 60_000L
        const val FOCUS_PAUSE_DELAY_MS = 800L
        const val SCREEN_OFF_FOCUS_RECOVERY_DELAY_MS = 800L
        const val SCREEN_OFF_RESUME_WINDOW_MS = 2_000L
        const val DUCK_FRACTION = 0.2f
        val RECOVERY_DELAYS_MS = longArrayOf(1_000, 3_000, 7_000, 15_000, 30_000)
    }
}
