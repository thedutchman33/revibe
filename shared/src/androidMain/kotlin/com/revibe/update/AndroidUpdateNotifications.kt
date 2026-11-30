package com.revibe.update

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.revibe.RevibeBuildInfo

internal const val UPDATE_ACTION_DOWNLOAD = "com.revibe.update.DOWNLOAD"
internal const val UPDATE_EXTRA_DOWNLOAD_URL = "download_url"
internal const val UPDATE_EXTRA_VERSION = "version"
internal const val UPDATE_EXTRA_SHA256 = "sha256"
internal const val UPDATE_EXTRA_APK_PATH = "apk_path"

internal const val UPDATE_NOTIFICATION_ID_AVAILABLE = 4100
internal const val UPDATE_NOTIFICATION_ID_PROGRESS = 4101
internal const val UPDATE_NOTIFICATION_ID_READY = 4102
internal const val UPDATE_NOTIFICATION_ID_INSTALLED = 4103
internal const val UPDATE_NOTIFICATION_ID_ERROR = 4104

private const val CHANNEL_AVAILABLE = "revibe_updates_available"
private const val CHANNEL_PROGRESS = "revibe_updates_progress"
private const val CHANNEL_COMPLETE = "revibe_updates_complete"
private const val PREFS = "revibe_update_notifications"
private const val KEY_AVAILABLE_VERSION = "available_version"
private const val PENDING_INTENT_FLAGS =
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
private const val ACCENT = 0xFF9BE15D.toInt()

/**
 * Android update notifications. The background check is deliberately separate
 * from the in-app update banner: WorkManager can run it while the activity is
 * gone, and the same notification actions can start a verified download.
 */
object UpdateNotifications {

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_AVAILABLE,
                "Update available",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "A newer Revibe release is ready to download."
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                "Update downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Progress while Revibe downloads an update."
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_COMPLETE,
                "Update complete",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Revibe update results."
            },
        )
    }

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = manager.getNotificationChannel(CHANNEL_AVAILABLE)
            if (channel?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    fun showAvailable(context: Context, update: AvailableUpdate) {
        ensureChannels(context)
        if (!canPost(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_AVAILABLE_VERSION, null) == update.version) return

        val notes = plainReleaseNotes(update.releaseNotes)
        val summary = if (update.mandatory) {
            "Install this update to keep using Revibe."
        } else {
            "Tap Download to get the new version."
        }
        val title = if (update.mandatory) {
            "Required Revibe update: ${update.version}"
        } else {
            "Revibe ${update.version} is available"
        }
        val notification = base(context, CHANNEL_AVAILABLE)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(notes.ifBlank { "Version ${update.version} is ready to download." }),
            )
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .addAction(
                android.R.drawable.stat_sys_download,
                "Download",
                downloadPendingIntent(context, update),
            )
            .build()

        post(context, UPDATE_NOTIFICATION_ID_AVAILABLE, notification)
        prefs.edit().putString(KEY_AVAILABLE_VERSION, update.version).apply()
    }

    internal fun buildProgressNotification(
        context: Context,
        version: String,
        percent: Int?,
    ): Notification = base(context, CHANNEL_PROGRESS)
        .setContentTitle("Downloading Revibe $version")
        .setContentText(if (percent == null) "Starting download…" else "$percent%")
        .setProgress(100, percent ?: 0, percent == null)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setSilent(true)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setAutoCancel(false)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(openApp(context))
        .build()

    internal fun showProgress(context: Context, version: String, percent: Int?) {
        if (!canPost(context)) return
        post(
            context,
            UPDATE_NOTIFICATION_ID_PROGRESS,
            buildProgressNotification(context, version, percent),
        )
    }

    internal fun showReady(context: Context, apkPath: String, version: String) {
        ensureChannels(context)
        if (!canPost(context)) return
        cancelAvailable(context)
        val installIntent = installPendingIntent(context, apkPath, version)
        val notification = base(context, CHANNEL_COMPLETE, android.R.drawable.stat_sys_download_done)
            .setContentTitle("Revibe $version is ready to install")
            .setContentText("Download complete and verified.")
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            // Keep this available if the user has to grant install permission first.
            .setAutoCancel(false)
            .setContentIntent(installIntent)
            .addAction(
                android.R.drawable.stat_sys_download_done,
                "Install",
                installIntent,
            )
            .build()
        post(context, UPDATE_NOTIFICATION_ID_READY, notification)
    }

    internal fun showError(context: Context, message: String) {
        ensureChannels(context)
        if (!canPost(context)) return
        val notification = base(context, CHANNEL_COMPLETE, android.R.drawable.stat_notify_error)
            .setContentTitle("Update download failed")
            .setContentText(message.take(180))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        post(context, UPDATE_NOTIFICATION_ID_ERROR, notification)
    }

    fun showInstalled(context: Context) {
        ensureChannels(context)
        if (!canPost(context)) return
        val notification = base(context, CHANNEL_COMPLETE, android.R.drawable.stat_sys_download_done)
            .setContentTitle("Revibe updated")
            .setContentText("Version ${RevibeBuildInfo.version} is installed.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Version ${RevibeBuildInfo.version} is installed. Your library and settings were kept."),
            )
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        post(context, UPDATE_NOTIFICATION_ID_INSTALLED, notification)
    }

    internal fun cancelAvailable(context: Context) {
        NotificationManagerCompat.from(context).cancel(UPDATE_NOTIFICATION_ID_AVAILABLE)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_AVAILABLE_VERSION)
            .apply()
    }

    fun cancelUpdateNotifications(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        manager.cancel(UPDATE_NOTIFICATION_ID_AVAILABLE)
        manager.cancel(UPDATE_NOTIFICATION_ID_PROGRESS)
        manager.cancel(UPDATE_NOTIFICATION_ID_READY)
        manager.cancel(UPDATE_NOTIFICATION_ID_INSTALLED)
        manager.cancel(UPDATE_NOTIFICATION_ID_ERROR)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, notification: Notification) {
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun base(
        context: Context,
        channel: String,
        icon: Int = android.R.drawable.stat_sys_download,
    ): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
            .setColor(ACCENT)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

    private fun plainReleaseNotes(raw: String): String {
        // The manifest shares desktop release notes; keep Android notifications
        // readable and leave out the Windows installer section.
        val androidNotes = raw.substringBefore("\n## Install").trim()
        return androidNotes
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "\$1")
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "\$1")
            .replace(Regex("__(.+?)__"), "\$1")
            .replace(Regex("`([^`]+)`"), "\$1")
            .replace(Regex("(?m)^\\s*[-*+]\\s+"), "• ")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
            .take(600)
    }

    private fun openApp(context: Context): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.packageName)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 4100, launch, PENDING_INTENT_FLAGS)
    }

    private fun downloadPendingIntent(
        context: Context,
        update: AvailableUpdate,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        4101,
        Intent(context, UpdateActionReceiver::class.java).apply {
            action = UPDATE_ACTION_DOWNLOAD
            putExtra(UPDATE_EXTRA_DOWNLOAD_URL, update.downloadUrl)
            putExtra(UPDATE_EXTRA_VERSION, update.version)
            putExtra(UPDATE_EXTRA_SHA256, update.sha256)
        },
        PENDING_INTENT_FLAGS,
    )

    private fun installPendingIntent(
        context: Context,
        apkPath: String,
        version: String,
    ): PendingIntent = PendingIntent.getActivity(
        context,
        4102,
        Intent(context, UpdateInstallActivity::class.java).apply {
            putExtra(UPDATE_EXTRA_APK_PATH, apkPath)
            putExtra(UPDATE_EXTRA_VERSION, version)
        },
        PENDING_INTENT_FLAGS,
    )
}
