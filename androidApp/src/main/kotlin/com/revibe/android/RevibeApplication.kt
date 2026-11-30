package com.revibe.android

import android.app.Application
import coil3.SingletonImageLoader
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
        UpdateScheduler.schedule(this)
        revibe = createAndroidRevibe(this, BuildConfig.VERSION_NAME)
        // Every AsyncImage, artwork loader and Media3 notification in the process
        // resolves through this one cache and fallback chain.
        SingletonImageLoader.setSafe { revibe.imageLoader }
        viewModel = AppViewModel(revibe.graph)
    }
}
