package com.revibe.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.WorkManager

/** Runs after the package installer replaces Revibe with the new APK. */
class UpdatePackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        WorkManager.getInstance(context).cancelUniqueWork(UPDATE_DOWNLOAD_WORK_NAME)
        UpdateNotifications.cancelUpdateNotifications(context)
        UpdateNotifications.showInstalled(context)
        UpdateScheduler.schedule(context)
    }
}
