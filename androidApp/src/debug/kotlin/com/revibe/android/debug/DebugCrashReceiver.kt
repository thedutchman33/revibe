package com.revibe.android.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Debug-source-set only. It lets a developer verify Crashlytics without adding
 * any crash-test entry point to the UI or to a release build.
 *
 * adb shell am broadcast -a com.revibe.android.debug.CRASH \
 *   -n com.revibe.android.debug/com.revibe.android.debug.DebugCrashReceiver
 * Add `--ez non_fatal true` to report a non-fatal instead.
 */
class DebugCrashReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val nonFatal = intent.getBooleanExtra(EXTRA_NON_FATAL, false)
        Handler(Looper.getMainLooper()).post {
            if (nonFatal) {
                runCatching {
                    FirebaseCrashlytics.getInstance().recordException(
                        IllegalStateException("Revibe manual Crashlytics test non-fatal (debug build)"),
                    )
                }
            } else {
                throw IllegalStateException("Revibe manual Crashlytics test crash (debug build)")
            }
        }
    }

    companion object {
        const val ACTION = "com.revibe.android.debug.CRASH"
        const val EXTRA_NON_FATAL = "non_fatal"
    }
}
