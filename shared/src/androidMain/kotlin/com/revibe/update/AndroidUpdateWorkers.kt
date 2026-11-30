package com.revibe.update

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.util.concurrent.TimeUnit

const val UPDATE_CHECK_WORK_NAME = "revibe_update_check"
internal const val UPDATE_DOWNLOAD_WORK_NAME = "revibe_update_download"
internal const val UPDATE_WORK_TAG = "revibe_update"

internal const val UPDATE_EXTRA_WORK_URL = UPDATE_EXTRA_DOWNLOAD_URL
internal const val UPDATE_EXTRA_WORK_VERSION = UPDATE_EXTRA_VERSION
internal const val UPDATE_EXTRA_WORK_SHA256 = UPDATE_EXTRA_SHA256

/** Called from Application.onCreate; WorkManager re-runs it while the app is closed. */
object UpdateScheduler {

    fun schedule(context: Context) {
        // Robolectric and other host-only environments can create the
        // Application without running the WorkManager startup initializer.
        if (!WorkManager.isInitialized()) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .addTag(UPDATE_WORK_TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UPDATE_CHECK_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}

/**
 * Runs without the UI. It reuses the same manifest client and policy as the
 * in-app Settings check, then posts the available-update notification.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        UpdateNotifications.ensureChannels(applicationContext)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        return try {
            val service = createAndroidUpdateService(applicationContext, scope)
            service.checkForUpdates(manual = false)
            val state = service.state.value
            val available = state.available
            if (state.phase == UpdatePhase.AVAILABLE && available != null && state.notify) {
                UpdateNotifications.showAvailable(applicationContext, available)
            } else if (state.phase == UpdatePhase.UP_TO_DATE ||
                (state.phase == UpdatePhase.AVAILABLE && !state.notify)
            ) {
                UpdateNotifications.cancelAvailable(applicationContext)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The periodic job will try again at the next interval.
            Result.success()
        } finally {
            scope.cancel()
        }
    }
}

/** Downloads an APK with a foreground progress notification. */
class UpdateDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val url = inputData.getString(UPDATE_EXTRA_WORK_URL) ?: return Result.failure()
        val version = inputData.getString(UPDATE_EXTRA_WORK_VERSION) ?: return Result.failure()
        val expectedHash = inputData.getString(UPDATE_EXTRA_WORK_SHA256) ?: return Result.failure()
        if (!url.startsWith("https://", ignoreCase = true)) return Result.failure()

        UpdateNotifications.ensureChannels(applicationContext)
        val destination = apkFile(applicationContext, version)
        val foreground = foregroundInfo(
            UpdateNotifications.buildProgressNotification(applicationContext, version, null),
        )

        return try {
            setForeground(foreground)
            var lastPercent: Int? = null
            val downloadedHash = AndroidUpdateDownloader().download(
                url = url,
                destinationPath = destination.absolutePath,
            ) { received, total ->
                val percent = total
                    ?.takeIf { it > 0L }
                    ?.let { ((received.toDouble() / it.toDouble()) * 100.0).toInt().coerceIn(0, 100) }
                if (percent != lastPercent) {
                    lastPercent = percent
                    UpdateNotifications.showProgress(applicationContext, version, percent)
                }
            }
            val onDiskHash = AndroidUpdateHasher.sha256(destination.absolutePath)
            if (!downloadedHash.equals(expectedHash, ignoreCase = true) ||
                !onDiskHash.equals(expectedHash, ignoreCase = true)
            ) {
                destination.delete()
                throw UpdateException("The downloaded APK failed its SHA-256 check.")
            }
            UpdateNotifications.showReady(applicationContext, destination.absolutePath, version)
            Result.success()
        } catch (cancelled: CancellationException) {
            destination.delete()
            throw cancelled
        } catch (error: Exception) {
            destination.delete()
            UpdateNotifications.showError(
                applicationContext,
                error.message ?: "The update could not be downloaded.",
            )
            Result.failure()
        }
    }

    private fun foregroundInfo(notification: Notification): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                UPDATE_NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(UPDATE_NOTIFICATION_ID_PROGRESS, notification)
        }

    private fun apkFile(context: Context, version: String): File {
        val safeVersion = version.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val directory = File(context.cacheDir, "updates/downloads").apply { mkdirs() }
        return File(directory, "Revibe-$safeVersion.apk")
    }
}

/** Notification action: start the download without opening the activity first. */
class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UPDATE_ACTION_DOWNLOAD) return
        val url = intent.getStringExtra(UPDATE_EXTRA_DOWNLOAD_URL) ?: return
        val version = intent.getStringExtra(UPDATE_EXTRA_VERSION) ?: return
        val sha256 = intent.getStringExtra(UPDATE_EXTRA_SHA256) ?: return
        enqueueUpdateDownload(context, url, version, sha256)
    }
}

internal fun enqueueUpdateDownload(
    context: Context,
    url: String,
    version: String,
    sha256: String,
) {
    val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
        .setConstraints(
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build(),
        )
        .setInputData(
            workDataOf(
                UPDATE_EXTRA_WORK_URL to url,
                UPDATE_EXTRA_WORK_VERSION to version,
                UPDATE_EXTRA_WORK_SHA256 to sha256,
            ),
        )
        .addTag(UPDATE_WORK_TAG)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        UPDATE_DOWNLOAD_WORK_NAME,
        ExistingWorkPolicy.KEEP,
        request,
    )
}
