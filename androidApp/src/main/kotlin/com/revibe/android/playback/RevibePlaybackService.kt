package com.revibe.android.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList
import com.revibe.android.MainActivity
import com.revibe.android.RevibeApplication
import com.revibe.playback.PlayerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Foreground media service. It owns the MediaSession (notification, lock screen,
 * Bluetooth and Android Auto-style controls) while the shared PlayerController
 * keeps ownership of the queue. Task removal does not stop ongoing playback.
 */
class RevibePlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var controller: PlayerController
    private lateinit var exo: ExoPlayer
    private lateinit var notificationProvider: CachedNotificationProvider
    private val artworkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serviceHandler = Handler(Looper.getMainLooper())
    private var foregroundLogged = false

    private val playbackListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            Log.i(
                SERVICE_TAG,
                "player state=${playbackStateName(playbackState)} pwr=${exo.playWhenReady} " +
                    "pos=${exo.currentPosition}",
            )
            schedulePromotion()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            Log.i(
                SERVICE_TAG,
                "isPlaying=$isPlaying pwr=${exo.playWhenReady} " +
                    "state=${playbackStateName(exo.playbackState)} pos=${exo.currentPosition}",
            )
            if (isPlaying) schedulePromotion()
        }
    }

    /**
     * Media3 can drop mediaPlayback foreground status when a track ends. A
     * one-shot promotion can be rejected while the app is in the background, so
     * keep checking for as long as audio is actually playing. This is what keeps
     * the OS from treating the service as idle and killing it later.
     */
    private val promotionTick = object : Runnable {
        override fun run() {
            promoteWhilePlaying()
            if (exo.playWhenReady && exo.playbackState != Player.STATE_IDLE) {
                serviceHandler.postDelayed(this, PROMOTION_RETRY_MS)
            }
        }
    }

    private fun schedulePromotion() {
        serviceHandler.removeCallbacks(promotionTick)
        serviceHandler.post(promotionTick)
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(SERVICE_TAG, "onCreate pid=${android.os.Process.myPid()}")
        val app = application as RevibeApplication
        controller = app.revibe.graph.player
        exo = app.revibe.engine.player

        // A track change briefly puts ExoPlayer in an idle state. If the service
        // hides its notification then, Media3 has to re-promote it from the
        // background; Android 12+ rejects that while the screen is locked, and
        // the OS stops the background service a minute later. Keeping the idle
        // notification leaves the media service in the foreground across the
        // transition so playback can continue with the screen off.
        setShowNotificationForIdlePlayer(
            MediaSessionService.SHOW_NOTIFICATION_FOR_IDLE_PLAYER_ALWAYS,
        )

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notificationProvider = CachedNotificationProvider(DefaultMediaNotificationProvider(this))
        setMediaNotificationProvider(notificationProvider)
        val built = MediaSession.Builder(this, ControllerPlayer(exo, controller))
            .setSessionActivity(sessionActivity)
            .setBitmapLoader(CoilBitmapLoader(this, app.revibe.imageLoader, artworkScope))
            .build()
        session = built
        exo.addListener(playbackListener)
        // Media3 only tracks sessions added to the service; without this the
        // default notification and foreground promotion never start.
        addSession(built)
        Log.i(SERVICE_TAG, "session=${Integer.toHexString(System.identityHashCode(built))} added")
        if (exo.isPlaying) schedulePromotion()
    }

    /**
     * Media3 demotes the service while ExoPlayer is momentarily idle between
     * tracks. Re-promoting through startForegroundService from the background is
     * refused on Android 12+, so do it directly with the last media notification
     * once the next track starts buffering. This keeps the service (and audio)
     * alive with the screen off.
     */
    private fun promoteWhilePlaying() {
        val state = exo.playbackState
        if (!exo.playWhenReady || state == Player.STATE_IDLE || state == Player.STATE_ENDED) return
        val latest = notificationProvider.latest
        if (latest == null) {
            Log.w(SERVICE_TAG, "no media notification cached yet; cannot promote")
            return
        }
        runCatching { startForeground(latest.notificationId, latest.notification) }
            .onSuccess {
                if (!foregroundLogged) {
                    foregroundLogged = true
                    Log.i(
                        SERVICE_TAG,
                        "foreground kept state=${playbackStateName(state)} pos=${exo.currentPosition}",
                    )
                }
            }
            .onFailure { Log.w(SERVICE_TAG, "Could not keep media service in foreground", it) }
    }

    /**
     * Media3 decides foreground status from "user engaged" (playing and
     * READY/BUFFERING). At a row boundary the player briefly has no source, so
     * its own decision is false and it demotes the service. Android then refuses
     * to promote it again from the lock screen. While a track is requested, keep
     * the service foreground through that gap; a real user pause still lets
     * Media3 hand foreground management back to its normal timeout.
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val keepForeground = startInForegroundRequired || exo.playWhenReady
        Log.i(
            SERVICE_TAG,
            "notification update required=$startInForegroundRequired keep=$keepForeground " +
                "pwr=${exo.playWhenReady} state=${playbackStateName(exo.playbackState)}",
        )
        super.onUpdateNotification(session, keepForeground)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep playing when the user swipes Revibe away; only a paused player
        // lets the system reclaim the service.
        val playing = session?.player?.playWhenReady == true && session?.player?.playbackState != Player.STATE_IDLE
        Log.i(SERVICE_TAG, "onTaskRemoved playing=$playing pwr=${exo.playWhenReady}")
        if (!playing) stopSelf()
    }

    override fun onDestroy() {
        Log.i(SERVICE_TAG, "onDestroy pwr=${exo.playWhenReady} state=${playbackStateName(exo.playbackState)}")
        serviceHandler.removeCallbacks(promotionTick)
        exo.removeListener(playbackListener)
        artworkScope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }

    /** Keeps the latest Media3 notification so the service can be re-promoted directly. */
    private class CachedNotificationProvider(
        private val delegate: MediaNotification.Provider,
    ) : MediaNotification.Provider {

        @Volatile
        var latest: MediaNotification? = null
            private set

        override fun createNotification(
            session: MediaSession,
            mediaButtons: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            callback: MediaNotification.Provider.Callback,
        ): MediaNotification = delegate
            .createNotification(session, mediaButtons, actionFactory, callback)
            .also { latest = it }

        override fun handleCustomCommand(
            session: MediaSession,
            action: String,
            extras: android.os.Bundle,
        ): Boolean = delegate.handleCustomCommand(session, action, extras)

        override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo =
            delegate.notificationChannelInfo
    }

    /**
     * Routes every system media command back through the shared controller, so
     * the notification's next/previous and the queue never disagree.
     */
    private class ControllerPlayer(
        private val exo: ExoPlayer,
        private val controller: PlayerController,
    ) : ForwardingPlayer(exo) {

        override fun getAvailableCommands(): Player.Commands = Player.Commands.Builder()
            .addAll(super.getAvailableCommands())
            .add(Player.COMMAND_PLAY_PAUSE)
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            .build()

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            -> true
            else -> super.isCommandAvailable(command)
        }

        override fun play() {
            if (!exo.isPlaying) controller.togglePlayPause()
        }

        override fun pause() {
            if (exo.isPlaying) controller.togglePlayPause()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady && !exo.isPlaying) controller.togglePlayPause()
            if (!playWhenReady && exo.isPlaying) controller.togglePlayPause()
        }

        override fun seekTo(positionMs: Long) = controller.seekTo(positionMs)

        override fun seekToNext() = controller.next()

        override fun seekToNextMediaItem() = controller.next()

        override fun seekToPrevious() {
            if (controller.state.value.positionMs > 3_000) controller.seekTo(0) else controller.previous()
        }

        override fun seekToPreviousMediaItem() = seekToPrevious()
    }

    private fun playbackStateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> state.toString()
    }

    private companion object {
        const val SERVICE_TAG = "RevibePlaybackService"
        const val PROMOTION_RETRY_MS = 15_000L
    }
}
