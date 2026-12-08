package com.revibe.android

import android.app.Application
import coil3.SingletonImageLoader
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.revibe.android.analytics.FirebaseAnalyticsTracker
import com.revibe.android.push.RevibeMessagingService
import com.revibe.android.push.RevibePush
import com.revibe.AndroidRevibe
import com.revibe.createAndroidRevibe
import com.revibe.ui.AppViewModel
import com.revibe.update.UpdateNotifications
import com.revibe.update.UpdateScheduler

/**
 * Process-wide Revibe state. The playback controller lives here rather than in
 * an Activity so music continues while the UI is gone; the MediaSessionService
 * attaches the notification and system controls to the same player.
 */
class RevibeApplication : Application() {

    lateinit var revibe: AndroidRevibe
        private set

    lateinit var viewModel: AppViewModel
        private set

    override fun onCreate() {
        super.onCreate()
        UpdateNotifications.ensureChannels(this)
        RevibePush.ensureChannel(this)
        UpdateScheduler.schedule(this)
        initializeFirebase()
        // Analytics and Crashlytics attach to the same default FirebaseApp that
        // FCM already uses; FCM token registration and delivery stay untouched.
        val analytics = FirebaseAnalyticsTracker(this)
        revibe = createAndroidRevibe(this, BuildConfig.VERSION_NAME, analytics)
        // Every AsyncImage, artwork loader and Media3 notification in the process
        // resolves through this one cache and fallback chain.
        SingletonImageLoader.setSafe { revibe.imageLoader }
        viewModel = AppViewModel(revibe.graph)
        registerPushToken()
    }

    /**
     * Firebase is configured from public build values instead of a checked-in
     * google-services.json, so a checkout without a Firebase project still runs.
     * The service-account credential never ships in the APK.
     */
    private fun initializeFirebase() {
        if (FirebaseApp.getApps(this).isNotEmpty()) return
        if (BuildConfig.FIREBASE_APP_ID.isBlank() ||
            BuildConfig.FIREBASE_API_KEY.isBlank() ||
            BuildConfig.FIREBASE_PROJECT_ID.isBlank() ||
            BuildConfig.FIREBASE_SENDER_ID.isBlank()
        ) {
            return
        }
        runCatching {
            FirebaseApp.initializeApp(
                this,
                FirebaseOptions.Builder()
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                    .build(),
            )
        }
    }

    /** Re-run after the notification permission is granted or changed. */
    fun registerPushToken() {
        // Do not advertise a device that Android is currently blocking. Once the
        // user grants notification access, MainActivity calls this again.
        if (!RevibePush.canPost(this)) return
        val prefs = getSharedPreferences(RevibeMessagingService.PREFS, MODE_PRIVATE)
        // A token saved by an earlier configured build is still useful.
        prefs.getString(RevibeMessagingService.KEY_TOKEN, null)?.let(viewModel::onFcmToken)
        if (FirebaseApp.getApps(this).isEmpty()) return
        runCatching {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (!task.isSuccessful) return@addOnCompleteListener
                val token = task.result ?: return@addOnCompleteListener
                prefs.edit().putString(RevibeMessagingService.KEY_TOKEN, token).apply()
                viewModel.onFcmToken(token)
            }
        }
    }
}
