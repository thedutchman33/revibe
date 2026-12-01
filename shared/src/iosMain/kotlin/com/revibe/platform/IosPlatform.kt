@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.platform

import com.revibe.AppDataReset
import com.revibe.FolderPicker
import com.revibe.data.IosLibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager

/** iOS has no user-visible folder picker for music libraries. */
class IosFolderPicker : FolderPicker {
    override suspend fun pickFolder(): String? = null
}

/**
 * Removes only Revibe's own container files. The app cannot restart itself on
 * iOS, so [relaunch] reports false and the UI asks the user to reopen Revibe.
 */
class IosDataReset(
    private val dataDirectory: String,
    private val store: IosLibraryStore,
) : AppDataReset {

    override suspend fun clearLocalData() = withContext(Dispatchers.Default) {
        store.close()
        val manager = NSFileManager.defaultManager
        val targets = listOf(
            "$dataDirectory/revibe.db",
            "$dataDirectory/revibe.db-wal",
            "$dataDirectory/revibe.db-shm",
            "$dataDirectory/revibe.db-journal",
            "$dataDirectory/cache",
        )
        targets.forEach { path ->
            if (manager.fileExistsAtPath(path)) {
                val removed = manager.removeItemAtPath(path, null)
                if (!removed && manager.fileExistsAtPath(path)) {
                    error("Could not delete ${path.substringAfterLast('/')}. Close Revibe and try again.")
                }
            }
        }
        Unit
    }

    override fun relaunch(): Boolean = false
}
