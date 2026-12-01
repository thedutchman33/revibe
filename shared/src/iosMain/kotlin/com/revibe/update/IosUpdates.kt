package com.revibe.update

import kotlinx.coroutines.CoroutineScope

/**
 * iOS applications update through the App Store. Revibe does not download or
 * execute binaries on iOS, so the update service is present in the graph but
 * permanently disabled by an empty manifest URL.
 */
private class DisabledManifestClient : UpdateManifestClient {
    override suspend fun fetch(url: String): String = error("Updates are delivered through the App Store.")
}

private class DisabledDownloader : UpdateDownloader {
    override suspend fun download(
        url: String,
        destinationPath: String,
        onProgress: (receivedBytes: Long, totalBytes: Long?) -> Unit,
    ): String = error("Updates are delivered through the App Store.")
}

private class DisabledHasher : UpdateFileHasher {
    override suspend fun sha256(path: String): String? = null
}

private class DisabledPublisherVerifier : PublisherVerifier {
    override suspend fun verify(path: String, expectedPublisher: String): PublisherCheck =
        PublisherCheck(PublisherStatus.UNAVAILABLE, message = "Not available on iOS.")
}

private class DisabledInstaller : UpdateInstaller {
    override suspend fun launch(installerPath: String, targetVersion: String): InstallHandoff =
        InstallHandoff(false, "Updates are delivered through the App Store.")

    override suspend fun discard(installerPath: String) = Unit
}

private class MemoryUpdateStateStore : UpdateStateStore {
    private var state = StoredUpdateState()
    private var installResult: InstallResult? = null

    override suspend fun load(): StoredUpdateState = state

    override suspend fun save(state: StoredUpdateState) {
        this.state = state
    }

    override suspend fun readInstallResult(): InstallResult? = installResult

    override suspend fun clearInstallResult() {
        installResult = null
    }
}

fun createIosUpdateService(appVersion: String, scope: CoroutineScope): UpdateService = UpdateService(
    config = UpdateConfig(
        currentVersion = appVersion,
        manifestUrl = "",
        publisher = "",
        updatesDirectory = "",
    ),
    manifestClient = DisabledManifestClient(),
    downloader = DisabledDownloader(),
    hasher = DisabledHasher(),
    publisherVerifier = DisabledPublisherVerifier(),
    installer = DisabledInstaller(),
    stateStore = MemoryUpdateStateStore(),
    scope = scope,
)
