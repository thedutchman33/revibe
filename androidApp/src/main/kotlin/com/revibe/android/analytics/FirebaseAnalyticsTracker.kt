package com.revibe.android.analytics

import android.content.Context
import android.os.Build
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.revibe.analytics.Analytics
import com.revibe.analytics.AnalyticsEvents
import com.revibe.analytics.AnalyticsParams
import com.revibe.android.BuildConfig

/**
 * Firebase implementation of [Analytics]. It is created only after
 * [FirebaseApp] has been initialized from the existing per-build values in
 * RevibeApplication, so it shares the FCM project and never creates a second
 * Firebase app.
 *
 * Every value is a short string or number. User content (emails, tokens,
 * searches, titles, provider urls, raw error messages) is never accepted here.
 */
class FirebaseAnalyticsTracker(context: Context) : Analytics {

    private val appContext = context.applicationContext

    private val firebaseAnalytics: FirebaseAnalytics? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            null
        } else {
            FirebaseAnalytics.getInstance(appContext).apply {
                setAnalyticsCollectionEnabled(true)
            }
        }
    }.getOrNull()

    private val crashlytics: FirebaseCrashlytics? = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            null
        } else {
            FirebaseCrashlytics.getInstance().apply {
                setCrashlyticsCollectionEnabled(true)
                setCustomKey("app_version", BuildConfig.VERSION_NAME)
                setCustomKey("build_type", BuildConfig.BUILD_TYPE)
                setCustomKey("platform", "Android")
                setCustomKey("android_version", Build.VERSION.RELEASE ?: "unknown")
                setCustomKey("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            }
        }
    }.getOrNull()

    init {
        // Firebase already reports first_open and session_start. This launch
        // event adds the local install count so returning users can be filtered
        // directly in Analytics instead of only through user engagement.
        logAppLaunch()
    }

    override fun logEvent(name: String, parameters: Map<String, Any>) {
        val analytics = firebaseAnalytics ?: return
        val bundle = Bundle()
        parameters.forEach { (key, value) ->
            when (value) {
                is String -> bundle.putString(key, value.take(MAX_STRING_VALUE))
                is Boolean -> bundle.putLong(key, if (value) 1L else 0L)
                is Int -> bundle.putLong(key, value.toLong())
                is Long -> bundle.putLong(key, value)
                is Float -> bundle.putDouble(key, value.toDouble())
                is Double -> bundle.putDouble(key, value)
                else -> bundle.putString(key, value.toString().take(MAX_STRING_VALUE))
            }
        }
        runCatching { analytics.logEvent(name, bundle) }
    }

    override fun logScreenView(screenName: String, screenClass: String) {
        crashlytics?.setCustomKey("current_screen", screenName.take(MAX_STRING_VALUE))
        crashlytics?.log("screen: $screenName")
        val analytics = firebaseAnalytics ?: return
        val bundle = Bundle().apply {
            putString("screen_name", screenName.take(MAX_STRING_VALUE))
            putString("screen_class", screenClass.take(MAX_STRING_VALUE))
        }
        runCatching { analytics.logEvent("screen_view", bundle) }
    }

    override fun recordNonFatal(error: Throwable, context: Map<String, String>) {
        val reporter = crashlytics ?: return
        context.forEach { (key, value) ->
            reporter.setCustomKey(key, value.take(MAX_STRING_VALUE))
        }
        reporter.log("non-fatal: ${error::class.simpleName ?: "error"}")
        runCatching { reporter.recordException(error) }
    }

    private fun logAppLaunch() {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val launchCount = prefs.getInt(KEY_LAUNCH_COUNT, 0) + 1
        prefs.edit().putInt(KEY_LAUNCH_COUNT, launchCount).apply()
        crashlytics?.setCustomKey("launch_count", launchCount)
        logEvent(
            AnalyticsEvents.APP_LAUNCH,
            mapOf(
                AnalyticsParams.LAUNCH_COUNT to launchCount,
                AnalyticsParams.IS_RETURNING_USER to if (launchCount > 1) 1 else 0,
            ),
        )
    }

    private companion object {
        const val PREFS = "revibe_analytics"
        const val KEY_LAUNCH_COUNT = "launch_count"

        /** Firebase truncates strings at 100 characters; do it explicitly. */
        const val MAX_STRING_VALUE = 100
    }
}
