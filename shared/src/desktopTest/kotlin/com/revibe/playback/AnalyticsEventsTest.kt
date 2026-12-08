package com.revibe.playback

import com.revibe.analytics.Analytics
import com.revibe.analytics.AnalyticsEvents
import com.revibe.analytics.AnalyticsParams
import com.revibe.analytics.AnalyticsSources
import com.revibe.data.JdbcLibraryStore
import com.revibe.library.LibraryRepository
import com.revibe.model.MusicSourceId
import com.revibe.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Playback analytics must describe the action, never the song. */
class AnalyticsEventsTest {

    @Test
    fun playbackLifecycleReportsAggregateFactsOnly() = runBlocking {
        val analytics = RecordingAnalytics()
        withHarness(analytics) { controller, engine ->
            controller.playQueue(
                tracks = listOf(track("Very Secret Song")),
                contextName = "Search",
                contextSource = AnalyticsSources.SEARCH,
            )
            delay(200)
            engine.lastListener?.onPlayingChanged(true)
            engine.lastListener?.onProgress(120_000)
            engine.lastListener?.onEnded()
            delay(200)

            val started = analytics.event(AnalyticsEvents.PLAYBACK_STARTED)
            assertEquals(AnalyticsSources.SEARCH, started[AnalyticsParams.PLAYBACK_SOURCE])
            assertEquals("local_file", started[AnalyticsParams.CONTENT_TYPE])
            assertEquals(1, started[AnalyticsParams.QUEUE_SIZE])
            assertEquals(0, started[AnalyticsParams.SHUFFLE_ENABLED])

            val completed = analytics.event(AnalyticsEvents.PLAYBACK_COMPLETED)
            assertEquals(200_000L, completed[AnalyticsParams.DURATION_MS])
            assertEquals(200_000L, completed[AnalyticsParams.LISTENED_MS])

            analytics.assertNoUserContent()
            assertTrue(analytics.nonFatals.isEmpty())
        }
    }

    @Test
    fun skipsAndErrorsAreCategorisedWithoutProviderMessages() = runBlocking {
        val analytics = RecordingAnalytics()
        withHarness(analytics) { controller, engine ->
            controller.playQueue(
                tracks = listOf(track("First Secret"), track("Second Secret")),
                contextName = "Playlist",
                contextSource = AnalyticsSources.PLAYLIST,
            )
            delay(200)
            engine.lastListener?.onPlayingChanged(true)
            engine.lastListener?.onProgress(5_000)
            controller.next()
            delay(200)

            val skipped = analytics.event(AnalyticsEvents.PLAYBACK_SKIPPED)
            assertEquals(AnalyticsSources.PLAYLIST, skipped[AnalyticsParams.PLAYBACK_SOURCE])
            assertEquals(5_000L, skipped[AnalyticsParams.POSITION_MS])
            assertEquals(5_000L, skipped[AnalyticsParams.LISTENED_MS])

            engine.lastListener?.onError("network timeout for https://secret.example/token")
            delay(100)

            val error = analytics.event(AnalyticsEvents.PLAYBACK_ERROR)
            assertEquals("network", error[AnalyticsParams.ERROR_CATEGORY])
            assertEquals(1, analytics.nonFatals.size)
            val (throwable, context) = analytics.nonFatals.single()
            assertFalse(throwable.message.orEmpty().contains("secret.example"))
            assertFalse(context.values.any { it.contains("secret.example") })
            analytics.assertNoUserContent()
        }
    }

    private suspend fun withHarness(
        analytics: Analytics,
        block: suspend (PlayerController, FakeEngine) -> Unit,
    ) {
        val dir = File(System.getProperty("java.io.tmpdir"), "revibe-analytics-${System.nanoTime()}")
            .apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = JdbcLibraryStore(File(dir, "analytics.db"), Dispatchers.IO)
        val engine = FakeEngine()
        val controller = PlayerController(
            engine = engine,
            library = LibraryRepository(store),
            scope = scope,
            autoplay = null,
            initialAutoplayEnabled = false,
            analytics = analytics,
        )
        try {
            block(controller, engine)
        } finally {
            controller.release()
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private fun track(title: String): Track = Track(
        id = "test-${title.hashCode()}",
        title = title,
        artist = "Secret Artist",
        album = "Secret Album",
        durationMs = 200_000,
        source = MusicSourceId.LOCAL,
        streamUrl = "https://secret.example/${title.hashCode()}",
    )

    private class FakeEngine : PlaybackEngine {
        var lastListener: PlaybackEngine.Listener? = null
        override fun setListener(listener: PlaybackEngine.Listener) { lastListener = listener }
        override fun load(uri: String, autoPlay: Boolean) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun setVolume(volume: Float) = Unit
        override fun stop() = Unit
        override fun release() = Unit
    }

    private class RecordingAnalytics : Analytics {
        val events = mutableListOf<Pair<String, Map<String, Any>>>()
        val nonFatals = mutableListOf<Pair<Throwable, Map<String, String>>>()

        override fun logEvent(name: String, parameters: Map<String, Any>) {
            events += name to parameters
        }

        override fun logScreenView(screenName: String, screenClass: String) {
            events += AnalyticsEvents.SCREEN_VIEW to mapOf("screen_name" to screenName)
        }

        override fun recordNonFatal(error: Throwable, context: Map<String, String>) {
            nonFatals += error to context
        }

        fun event(name: String): Map<String, Any> =
            events.firstOrNull { it.first == name }?.second
                ?: error("Missing $name; recorded ${events.map { it.first }}")

        fun assertNoUserContent() {
            val leaked = events.flatMap { it.second.values }.map { it.toString() } +
                nonFatals.flatMap { (error, context) ->
                    listOf(error.message.orEmpty()) + context.values
                }
            assertTrue(
                leaked.none { it.contains("Secret", ignoreCase = true) || it.contains("secret.example") },
                "Analytics leaked user content: $leaked",
            )
        }
    }
}
