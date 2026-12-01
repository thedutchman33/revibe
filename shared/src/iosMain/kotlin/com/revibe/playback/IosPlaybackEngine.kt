@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.playback

import com.revibe.model.Track
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.addPeriodicTimeObserverForInterval
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.rate
import platform.AVFoundation.removeTimeObserver
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
import platform.AVFAudio.setActive
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSTimer
import platform.Foundation.NSURL
import platform.Foundation.numberWithDouble
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.darwin.dispatch_get_main_queue

/**
 * Native iOS audio output. AVPlayer owns decoding and output; the shared
 * PlayerController still owns every queue decision.
 *
 * The engine configures a playback AVAudioSession so audio continues with the
 * screen locked, publishes Now Playing metadata, answers lock-screen and
 * headphone remote commands, pauses for interruptions, and stops when the
 * active output device disappears.
 *
 * InnerTubeX can return Opus-in-WebM, which AVPlayer cannot decode. The shared
 * resolver prefers AAC/MP4; a stream that AVPlayer rejects surfaces as a normal
 * playback error so the controller can resolve another format.
 */
class IosPlaybackEngine : PlaybackEngine {

    private var listener: PlaybackEngine.Listener? = null
    private var player: AVPlayer? = null
    private var item: AVPlayerItem? = null
    private var timeObserver: Any? = null
    private var endObserver: Any? = null
    private var interruptionObserver: Any? = null
    private var routeObserver: Any? = null
    private var readyTimer: NSTimer? = null
    private var released = false

    private var volume = 0.85f
    private var durationMs = 0L
    private var resumeAfterInterruption = false
    private var stopped = true

    /** Set by the graph so Now Playing can carry the current track's metadata. */
    var trackProvider: (() -> Track?)? = null

    override val keepPlayingAcrossLoads: Boolean = true

    init {
        configureSession()
        observeAudioSession()
        configureRemoteCommands()
    }

    override fun setListener(listener: PlaybackEngine.Listener) {
        this.listener = listener
    }

    override fun load(uri: String, autoPlay: Boolean) {
        if (released) return
        val url = NSURL.URLWithString(uri)
        if (url == null) {
            listener?.onError("This track does not have a playable URL.")
            return
        }
        teardownPlayer()
        stopped = false
        durationMs = 0
        listener?.onBuffering(true)

        val newItem = AVPlayerItem(uRL = url)
        val newPlayer = AVPlayer(uRL = url)
        newPlayer.volume = volume
        item = newItem
        player = newPlayer
        attachObservers(newPlayer, newItem)
        updateNowPlaying()

        readyTimer = NSTimer.scheduledTimerWithTimeInterval(0.1, repeats = true) { timer ->
            val currentItem = item
            if (released || currentItem !== newItem) {
                timer?.invalidate()
            } else {
                when (currentItem.status) {
                    AVPlayerItemStatusReadyToPlay -> {
                        timer?.invalidate()
                        readyTimer = null
                        durationMs = (CMTimeGetSeconds(currentItem.duration) * 1000.0).toLong().coerceAtLeast(0)
                        listener?.onReady(durationMs)
                        listener?.onBuffering(false)
                        if (autoPlay) {
                            newPlayer.play()
                            listener?.onPlayingChanged(true)
                        }
                        updateNowPlaying()
                    }
                    AVPlayerItemStatusFailed -> {
                        timer?.invalidate()
                        readyTimer = null
                        listener?.onBuffering(false)
                        listener?.onPlayingChanged(false)
                        listener?.onError(currentItem.error?.localizedDescription ?: "Playback failed.")
                    }
                    else -> Unit
                }
            }
        }
    }

    override fun play() {
        if (released) return
        val current = player ?: return
        stopped = false
        current.play()
        listener?.onPlayingChanged(true)
        updateNowPlaying()
    }

    override fun pause() {
        if (released) return
        player?.pause()
        listener?.onPlayingChanged(false)
        updateNowPlaying()
    }

    override fun seekTo(positionMs: Long) {
        val current = player ?: return
        val seconds = (positionMs.coerceAtLeast(0) / 1000.0)
        current.seekToTime(CMTimeMakeWithSeconds(seconds, 600))
        listener?.onProgress(positionMs.coerceAtLeast(0))
        updateNowPlaying()
    }

    override fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        this.volume = clamped
        player?.volume = clamped
    }

    override fun stop() {
        teardownPlayer()
        stopped = true
        durationMs = 0
        listener?.onProgress(0)
        listener?.onBuffering(false)
        listener?.onPlayingChanged(false)
    }

    override fun release() {
        if (released) return
        released = true
        teardownPlayer()
        interruptionObserver?.let(NSNotificationCenter.defaultCenter::removeObserver)
        routeObserver?.let(NSNotificationCenter.defaultCenter::removeObserver)
        interruptionObserver = null
        routeObserver = null
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
        AVAudioSession.sharedInstance().setActive(false, error = null)
    }

    // ---------------------------------------------------------------- observers

    private fun attachObservers(current: AVPlayer, currentItem: AVPlayerItem) {
        timeObserver = current.addPeriodicTimeObserverForInterval(
            CMTimeMakeWithSeconds(0.25, 600),
            dispatch_get_main_queue(),
        ) { time ->
            val seconds = CMTimeGetSeconds(time)
            if (!seconds.isNaN() && !stopped) {
                listener?.onProgress((seconds * 1000.0).toLong().coerceAtLeast(0))
                updateNowPlaying()
            }
        }
        endObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            AVPlayerItemDidPlayToEndTimeNotification,
            object = currentItem,
            queue = NSOperationQueue.mainQueue,
        ) {
            if (released) return@addObserverForName
            stopped = true
            listener?.onProgress(durationMs)
            listener?.onPlayingChanged(false)
            listener?.onEnded()
            updateNowPlaying()
        }
    }

    private fun teardownPlayer() {
        readyTimer?.invalidate()
        readyTimer = null
        endObserver?.let(NSNotificationCenter.defaultCenter::removeObserver)
        endObserver = null
        val current = player
        if (current != null) {
            timeObserver?.let(current::removeTimeObserver)
            timeObserver = null
            current.pause()
            current.replaceCurrentItemWithPlayerItem(null)
        }
        player = null
        item = null
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
    }

    private fun configureSession() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, error = null)
        session.setActive(true, error = null)
    }

    private fun observeAudioSession() {
        interruptionObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            AVAudioSessionInterruptionNotification,
            object = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val info = notification?.userInfo
            when ((info?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue) {
                AVAudioSessionInterruptionTypeBegan -> {
                    resumeAfterInterruption = player?.rate?.let { it > 0f } == true
                    player?.pause()
                    listener?.onPlayingChanged(false)
                    updateNowPlaying()
                }
                AVAudioSessionInterruptionTypeEnded -> {
                    val options = (info?.get(AVAudioSessionInterruptionOptionKey) as? NSNumber)?.unsignedLongValue ?: 0uL
                    val shouldResume = (options and AVAudioSessionInterruptionOptionShouldResume) != 0uL
                    if (shouldResume && resumeAfterInterruption) {
                        resumeAfterInterruption = false
                        play()
                    }
                }
            }
        }
        routeObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            AVAudioSessionRouteChangeNotification,
            object = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val reason = (notification?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedLongValue
            if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                // Headphones were unplugged or a Bluetooth device disconnected.
                resumeAfterInterruption = false
                player?.pause()
                listener?.onPlayingChanged(false)
                updateNowPlaying()
            }
        }
    }

    private fun configureRemoteCommands() {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.playCommand.addTargetWithHandler {
            play()
            MPRemoteCommandHandlerStatusSuccess
        }
        center.pauseCommand.addTargetWithHandler {
            pause()
            MPRemoteCommandHandlerStatusSuccess
        }
        center.togglePlayPauseCommand.addTargetWithHandler {
            if (player?.rate?.let { it > 0f } == true) pause() else play()
            MPRemoteCommandHandlerStatusSuccess
        }
        center.nextTrackCommand.addTargetWithHandler {
            listener?.onEnded()
            MPRemoteCommandHandlerStatusSuccess
        }
        center.previousTrackCommand.addTargetWithHandler {
            seekTo(0)
            MPRemoteCommandHandlerStatusSuccess
        }
        center.changePlaybackPositionCommand.addTargetWithHandler {
            MPRemoteCommandHandlerStatusCommandFailed
        }
    }

    private fun updateNowPlaying() {
        val current = player ?: run {
            MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
            return
        }
        val track = trackProvider?.invoke()
        val position = current.currentTime()
        val seconds = CMTimeGetSeconds(position).takeIf { !it.isNaN() } ?: 0.0
        val rate = if (current.rate > 0f) 1.0 else 0.0
        val durationSeconds = if (durationMs > 0) durationMs / 1000.0 else 0.0
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = mapOf(
            MPMediaItemPropertyTitle to (track?.title ?: "Revibe"),
            MPMediaItemPropertyArtist to (track?.artist ?: ""),
            MPMediaItemPropertyAlbumTitle to (track?.album ?: ""),
            MPMediaItemPropertyPlaybackDuration to NSNumber.numberWithDouble(durationSeconds),
            MPNowPlayingInfoPropertyElapsedPlaybackTime to NSNumber.numberWithDouble(seconds),
            MPNowPlayingInfoPropertyPlaybackRate to NSNumber.numberWithDouble(rate),
        )
    }
}
