package com.revibe.local

import com.revibe.library.LibraryStore
import com.revibe.model.ScanReport
import com.revibe.model.Track

/**
 * Local files on iOS live inside the app sandbox. The shared library still owns
 * any rows created by a future Files-app import, but folder scanning is not
 * available because iOS does not expose arbitrary filesystem folders. The UI
 * reports this honestly instead of pretending a scan ran.
 */
class IosLocalLibrary(
    private val store: LibraryStore,
) : LocalLibrary {

    override suspend fun folders(): List<String> = store.scanFolders()

    override suspend fun addFolder(path: String) = store.addScanFolder(path)

    override suspend fun removeFolder(path: String) = store.removeScanFolder(path)

    override suspend fun tracks(): List<Track> = store.localTracks()

    override suspend fun scan(onProgress: (scanned: Int, total: Int) -> Unit): ScanReport {
        onProgress(0, 0)
        return ScanReport(
            errors = listOf(
                "Folder scanning is not available on iOS. Local playback needs a Files-app importer, which is not implemented yet.",
            ),
        )
    }
}
