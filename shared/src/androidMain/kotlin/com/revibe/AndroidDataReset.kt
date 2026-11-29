package com.revibe

import android.content.Context
import android.content.Intent
import com.revibe.account.AndroidAuthSessionStore
import com.revibe.data.AndroidLibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import kotlin.system.exitProcess

/**
 * Android reset. Every path here is private to `com.revibe.android`; the Windows
 * app, other devices and the Supabase project are never touched.
 */
class AndroidDataReset(
    context: Context,
    private val store: AndroidLibraryStore,
) : AppDataReset {

    private val appContext = context.applicationContext

    override suspend fun clearLocalData() = withContext(Dispatchers.IO) {
        // Wipe first: SQLite may keep the file mapped, so an empty schema is the
        // guarantee that matters, and deleteDatabase below removes the file on a
        // device when the handle has been released.
        store.clearAllLocalData()
        store.close()
        val database = appContext.getDatabasePath(DATABASE_NAME)
        appContext.deleteDatabase(DATABASE_NAME)
        // deleteDatabase covers these on a device; deleting explicitly also
        // handles a helper that never opened and leaves no sidecars behind.
        listOf(
            database,
            File("${database.path}-wal"),
            File("${database.path}-shm"),
            File("${database.path}-journal"),
        ).forEach { it.delete() }

        PREFERENCES.forEach { appContext.deleteSharedPreferences(it) }
        appContext.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        appContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        deleteSessionKey()
    }

    override fun relaunch(): Boolean {
        val intent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (runCatching { appContext.startActivity(intent) }.isFailure) return false
        exitProcess(0)
    }

    /** The Keystore key only decrypts the session that was just deleted. */
    private fun deleteSessionKey() {
        runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE)
                .apply { load(null) }
                .deleteEntry(AndroidAuthSessionStore.SESSION_ALIAS)
        }
    }

    private companion object {
        const val DATABASE_NAME = "revibe.db"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        val PREFERENCES = listOf(
            "revibe.account",
            "revibe.account.recovery",
            "revibe_updates",
        )
    }
}
