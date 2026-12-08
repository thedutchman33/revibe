package com.revibe.android.analytics

import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A checkout without Firebase build values must still start: FCM registration
 * is already disabled in that case, and analytics must degrade the same way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseAnalyticsTrackerTest {

    @Test
    fun unconfiguredFirebaseBuildIsASafeNoOp() {
        val tracker = FirebaseAnalyticsTracker(ApplicationProvider.getApplicationContext())
        tracker.logScreenView("home")
        tracker.logEvent("playback_started", mapOf("duration_ms" to 1L))
        tracker.recordNonFatal(RuntimeException("test failure"), mapOf("screen" to "search"))
    }
}
