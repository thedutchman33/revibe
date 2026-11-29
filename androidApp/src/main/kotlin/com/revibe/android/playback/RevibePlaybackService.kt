package com.revibe.android.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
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
    private val artworkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val app = application as RevibeApplication
        controller = app.revibe.graph.player
        exo = app.revibe.engine.player

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val built = MediaSession.Builder(this, ControllerPlayer(exo, controller))
            .setSessionActivity(sessionActivity)
            .setBitmapLoader(CoilBitmapLoader(this, app.revibe.imageLoader, artworkScope))
            .build()
        session = built
        // Media3 only tracks sessions added to the service; without this the
        // default notification and foreground promotion never start.
        addSession(built)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep playing when the user swipes Revibe away; only a paused player
        // lets the system reclaim the service.
        val playing = session?.player?.playWhenReady == true && session?.player?.playbackState != Player.STATE_IDLE
        if (!playing) stopSelf()
    }

    override fun onDestroy() {
        artworkScope.cancel()
        session?.release()
        session = null
        super.onDestroy()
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
}
