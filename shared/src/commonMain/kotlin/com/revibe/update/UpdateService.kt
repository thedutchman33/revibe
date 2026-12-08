package com.revibe.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Owns update policy and state. Network work runs on [scope], never on the UI
 * thread; playback is never paused or blocked by an available update.
 */
class UpdateService(
    private val config: UpdateConfig,
    private val manifestClient: UpdateManifestClient,
    private val downloader: UpdateDownloader,
    private val hasher: UpdateFileHasher,
    private val publisherVerifier: PublisherVerifier,
    private val installer: UpdateInstaller,
    private val stateStore: UpdateStateStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val startupDelayMs: Long = 10_000L,
    private val checkIntervalMs: Long = 6L * 60L * 60L * 1_000L,
    private val remindCooldownMs: Long = 24L * 60L * 60L * 1_000L,
) {
    private val currentVersion = SemanticVersion.parseOrNull(config.currentVersion)
    private var installedVersionCode: Int = config.currentVersionCode
    private val initial = when {
        currentVersion == null -> UpdateState(
            phase = UpdatePhase.ERROR,
            currentVersion = config.currentVersion,
            message = "This build has an invalid version number.",
        )
        config.manifestUrl.isBlank() -> UpdateState(
            phase = UpdatePhase.DISABLED,
            currentVersion = config.currentVersion,
            message = "Update checks are not configured for this build.",
        )
        else -> UpdateState(
            phase = UpdatePhase.IDLE,
            currentVersion = config.currentVersion,
            policyLoaded = false,
        )
    }
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val checkMutex = Mutex()
    private val installMutex = Mutex()
    private var started = false
    private var loopJob: Job? = null
    private var rememberedSkip: String? = null
    private var rememberedRemind: Long = 0L

    /** Installed by the desktop main window so a launched installer can close the app safely. */
    var onShutdownRequested: (() -> Unit)? = null

    fun start() {
        if (started) return
        started = true
        loopJob = scope.launch {
            val stored = runCatching { stateStore.load() }.getOrDefault(StoredUpdateState())
            rememberedSkip = stored.skippedVersion
            rememberedRemind = stored.remindAfter
            if (config.manifestUrl.isBlank() || currentVersion == null) {
                _state.value = _state.value.copy(
                    lastCheckedAt = stored.lastCheckedAt.takeIf { it > 0L },
                    policyLoaded = true,
                )
                return@launch
            }
            // Restore a cached mandatory policy before the first frame, so the app
            // never opens for a version that is already known to be unsupported.
            val required = minimumAboveInstalled(stored.requiredMinimumVersionCode.takeIf { it > 0 })
            val cached = required?.let { stored.cachedMandatoryUpdate(it) }
            _state.value = UpdateState(
                phase = if (cached != null) UpdatePhase.AVAILABLE else UpdatePhase.IDLE,
                currentVersion = config.currentVersion,
                available = cached,
                message = if (required != null) "This update is required." else null,
                lastCheckedAt = stored.lastCheckedAt.takeIf { it > 0L },
                notify = required != null,
                canSkip = cached == null,
                canRemind = cached == null,
                requiredMinimumVersionCode = required,
                requiredVersion = cached?.version,
                policyLoaded = true,
            )
            recoverInstallResult()
            if (startupDelayMs > 0L) delay(startupDelayMs)
            checkForUpdates(manual = false)
            while (isActive && checkIntervalMs > 0L) {
                delay(checkIntervalMs)
                checkForUpdates(manual = false)
            }
        }
    }

    fun checkNow() {
        scope.launch { checkForUpdates(manual = true) }
    }

    fun installNow() {
        scope.launch { installUpdate() }
    }

    /**
     * Fetches the manifest and updates [state]. A manual check bypasses a skip or
     * a "remind me later" suppression, but never bypasses mandatory policy.
     */
    suspend fun checkForUpdates(manual: Boolean): Boolean {
        if (currentVersion == null || config.manifestUrl.isBlank()) return false
        // Keep the post-install confirmation visible until the user dismisses it.
        if (_state.value.phase == UpdatePhase.INSTALLED) return false
        if (_state.value.phase in BUSY_PHASES) return false
        if (!checkMutex.tryLock()) return false
        try {
            _state.value = _state.value.copy(
                phase = UpdatePhase.CHECKING,
                message = null,
                progress = null,
                notify = false,
            )
            val raw = manifestClient.fetch(config.manifestUrl)
            if (raw.length > MAX_MANIFEST_BYTES) {
                throw UpdateException("The update manifest is too large.")
            }
            val manifest = UpdateManifestParser.parse(raw)
            val latest = SemanticVersion.parse(manifest.latestVersion)
            val minimum = manifest.minimumVersion
                ?.takeIf { it.isNotBlank() }
                ?.let { SemanticVersion.parse(it) }
            if (minimum != null && latest < minimum) {
                throw UpdateException("The update manifest has an invalid version range.")
            }

            val now = clock()
            val stored = runCatching { stateStore.load() }.getOrDefault(StoredUpdateState())
            // Compare versionCodes, not names, and keep the highest policy ever
            // seen so malformed or regressed metadata cannot unlock the app.
            val required = minimumAboveInstalled(
                stored.requiredMinimumVersionCode.takeIf { it > 0 },
                manifest.minimumVersionCode?.takeIf { it > 0 },
                _state.value.requiredMinimumVersionCode,
            )
            val policy = if (required == null) {
                stored.copy(
                    lastCheckedAt = now,
                    requiredMinimumVersionCode = 0,
                    mandatoryVersion = null,
                    mandatoryDownloadUrl = null,
                    mandatorySha256 = null,
                    mandatoryReleaseNotes = null,
                )
            } else {
                stored.copy(lastCheckedAt = now, requiredMinimumVersionCode = required)
            }

            if (latest <= currentVersion) {
                runCatching { stateStore.save(policy) }
                _state.value = UpdateState(
                    phase = UpdatePhase.UP_TO_DATE,
                    currentVersion = config.currentVersion,
                    message = "You're on the latest version.",
                    lastCheckedAt = now,
                    requiredMinimumVersionCode = required,
                    requiredVersion = minimum
                        ?.takeIf { required != null && currentVersion < it }
                        ?.toString(),
                    policyLoaded = true,
                )
                return true
            }

            val available = validateAvailable(manifest, latest, minimum, required)
            val mandatory = available.mandatory
            val skipped = (stored.skippedVersion ?: rememberedSkip) == available.version
            val reminded = maxOf(stored.remindAfter, rememberedRemind) > now
            val notify = mandatory || manual || (!skipped && !reminded)
            runCatching {
                stateStore.save(
                    policy.copy(
                        mandatoryVersion = available.version.takeIf { mandatory },
                        mandatoryDownloadUrl = available.downloadUrl.takeIf { mandatory },
                        mandatorySha256 = available.sha256.takeIf { mandatory },
                        mandatoryReleaseNotes = available.releaseNotes.takeIf { mandatory },
                    ),
                )
            }
            _state.value = UpdateState(
                phase = UpdatePhase.AVAILABLE,
                currentVersion = config.currentVersion,
                available = available,
                message = when {
                    mandatory -> "This update is required."
                    skipped -> "You skipped this version."
                    reminded -> "Reminder paused."
                    else -> "Version ${available.version} is available."
                },
                lastCheckedAt = now,
                notify = notify,
                canSkip = !mandatory,
                canRemind = !mandatory,
                requiredMinimumVersionCode = required,
                requiredVersion = available.version.takeIf { mandatory },
                policyLoaded = true,
            )
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val fallback = when (error) {
                is UpdateException -> error.message
                else -> "Could not check for updates."
            } ?: "Could not check for updates."
            _state.value = _state.value.copy(
                phase = UpdatePhase.ERROR,
                message = fallback,
                progress = null,
                notify = _state.value.available != null,
            )
            return false
        } finally {
            checkMutex.unlock()
        }
    }

    suspend fun installUpdate(): Boolean {
        if (_state.value.phase in BUSY_PHASES) return false
        if (!installMutex.tryLock()) return false
        try {
            var available = _state.value.available
            if (available == null) {
                checkForUpdates(manual = true)
                available = _state.value.available
            }
            val update = available ?: return false
            if (config.publisher.isBlank() && !config.allowUnsignedInstaller) {
                throw UpdateException(
                    "This build has no pinned publisher. Unsigned automatic installation is disabled.",
                )
            }
            if (!update.downloadUrl.startsWith("https://", ignoreCase = true)) {
                throw UpdateException("The installer URL is not HTTPS.")
            }
            val installerExtension = installerExtensionFor(update.downloadUrl, config.installerExtensions)
                ?: throw UpdateException(unsupportedInstallerMessage())

            val safeVersion = update.version.replace(Regex("[^0-9A-Za-z._-]"), "_")
            val destination =
                "${config.updatesDirectory.trimEnd('/', '\\')}/downloads/Revibe-$safeVersion.$installerExtension"
            _state.value = _state.value.copy(
                phase = UpdatePhase.DOWNLOADING,
                available = update,
                message = "Downloading ReVibe ${update.version}…",
                progress = 0f,
                notify = true,
            )

            var lastPercent = -1
            val downloadedHash = downloader.download(update.downloadUrl, destination) { received, total ->
                val percent = total
                    ?.takeIf { it > 0L }
                    ?.let { ((received.toDouble() / it.toDouble()) * 100.0).toInt().coerceIn(0, 100) }
                if (percent != null && percent != lastPercent) {
                    lastPercent = percent
                    _state.value = _state.value.copy(
                        phase = UpdatePhase.DOWNLOADING,
                        progress = percent / 100f,
                        message = "Downloading ReVibe ${update.version}… $percent%",
                    )
                }
            }

            _state.value = _state.value.copy(
                phase = UpdatePhase.VERIFYING,
                progress = null,
                message = "Verifying download integrity…",
            )
            val hashedOnDisk = hasher.sha256(destination)
            if (hashedOnDisk == null) {
                installer.discard(destination)
                throw UpdateException("The downloaded installer could not be read.")
            }
            if (!hashedOnDisk.equals(update.sha256, ignoreCase = true) ||
                !downloadedHash.equals(update.sha256, ignoreCase = true)
            ) {
                installer.discard(destination)
                throw UpdateException(
                    "The downloaded installer failed its SHA-256 check and was discarded.",
                )
            }

            if (config.publisher.isNotBlank()) {
                _state.value = _state.value.copy(
                    phase = UpdatePhase.VERIFYING,
                    message = "Verifying the Windows publisher signature…",
                )
                val publisher = publisherVerifier.verify(destination, config.publisher)
                if (publisher.status != PublisherStatus.VALID) {
                    installer.discard(destination)
                    throw UpdateException(
                        publisher.message
                            ?: "The installer signature could not be verified and was discarded.",
                    )
                }
            } else {
                _state.value = _state.value.copy(
                    phase = UpdatePhase.VERIFYING,
                    message = "Verifying the unsigned installer by SHA-256…",
                )
            }
            // Re-hash after the signature check so a changed file is never launched.
            if (!hasher.sha256(destination).equals(update.sha256, ignoreCase = true)) {
                installer.discard(destination)
                throw UpdateException("The installer changed after verification and was discarded.")
            }

            _state.value = _state.value.copy(
                phase = UpdatePhase.INSTALLING,
                progress = null,
                message = "Closing ReVibe and running the verified installer…",
                notify = true,
            )
            val handoff = installer.launch(destination, update.version)
            if (!handoff.accepted) {
                installer.discard(destination)
                throw UpdateException(handoff.message ?: "The installer could not be started.")
            }
            onShutdownRequested?.invoke()
            // Desktop exits into the installer. On Android the package installer can
            // be dismissed, so never leave the UI stuck on "Installing" forever.
            scope.launch {
                delay(120_000L)
                val current = _state.value
                if (current.phase == UpdatePhase.INSTALLING && current.available?.version == update.version) {
                    _state.value = current.copy(
                        phase = UpdatePhase.AVAILABLE,
                        message = "The installer was not completed. Tap Install update to try again.",
                        notify = true,
                    )
                }
            }
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: LinkageError) {
            // A packaged runtime missing java.net.http used to kill this coroutine
            // with NoClassDefFoundError and leave the UI on "Downloading 0%".
            _state.value = _state.value.copy(
                phase = UpdatePhase.ERROR,
                message = "The updater is missing a required runtime component. " +
                    "Reinstall ReVibe from the official installer and try again.",
                progress = null,
                notify = true,
            )
            return false
        } catch (error: Exception) {
            val message = when (error) {
                is UpdateException -> error.message
                else -> "The update could not be installed."
            } ?: "The update could not be installed."
            _state.value = _state.value.copy(
                phase = UpdatePhase.ERROR,
                message = message,
                progress = null,
                notify = true,
            )
            return false
        } finally {
            installMutex.unlock()
        }
    }

    fun remindLater() {
        val current = _state.value
        val update = current.available ?: return
        if (update.mandatory) return
        rememberedRemind = clock() + remindCooldownMs
        _state.value = current.copy(
            notify = false,
            message = "We'll remind you about ReVibe ${update.version} later.",
        )
        scope.launch {
            val stored = runCatching { stateStore.load() }.getOrDefault(StoredUpdateState())
            runCatching { stateStore.save(stored.copy(remindAfter = clock() + remindCooldownMs)) }
        }
    }

    fun skipVersion() {
        val current = _state.value
        val update = current.available ?: return
        if (update.mandatory) return
        rememberedSkip = update.version
        _state.value = current.copy(
            notify = false,
            message = "You skipped ReVibe ${update.version}.",
        )
        scope.launch {
            val stored = runCatching { stateStore.load() }.getOrDefault(StoredUpdateState())
            runCatching { stateStore.save(stored.copy(skippedVersion = update.version)) }
        }
    }

    /** Dismisses a completed-update confirmation or a non-mandatory notice. */
    fun dismissNotice() {
        val current = _state.value
        if (current.phase == UpdatePhase.INSTALLED) {
            _state.value = current.copy(
                phase = UpdatePhase.IDLE,
                message = null,
                notify = false,
            )
        } else if (!current.available?.mandatory.orFalse()) {
            _state.value = current.copy(notify = false)
        }
    }

    /**
     * Rechecks the installed versionCode when Android returns to the app: the
     * package installer can be cancelled or finish without killing this process.
     */
    fun onReturnedFromInstaller(versionCode: Int) {
        refreshInstalledVersion(versionCode)
        val current = _state.value
        if (current.phase == UpdatePhase.INSTALLING && current.requiredMinimumVersionCode != null) {
            _state.value = current.copy(
                phase = UpdatePhase.AVAILABLE,
                progress = null,
                message = "The installer closed before finishing. This update is still required.",
                notify = true,
            )
        }
    }

    /** Clears the mandatory gate once the installed code satisfies the policy. */
    fun refreshInstalledVersion(versionCode: Int) {
        if (versionCode <= 0) return
        installedVersionCode = versionCode
        val required = _state.value.requiredMinimumVersionCode ?: return
        if (versionCode < required) return
        _state.value = _state.value.copy(
            phase = UpdatePhase.IDLE,
            available = null,
            message = null,
            progress = null,
            notify = false,
            canSkip = false,
            canRemind = false,
            requiredMinimumVersionCode = null,
            requiredVersion = null,
        )
        scope.launch {
            val stored = runCatching { stateStore.load() }.getOrDefault(StoredUpdateState())
            runCatching {
                stateStore.save(
                    stored.copy(
                        requiredMinimumVersionCode = 0,
                        mandatoryVersion = null,
                        mandatoryDownloadUrl = null,
                        mandatorySha256 = null,
                        mandatoryReleaseNotes = null,
                    ),
                )
            }
        }
    }

    /** Effective minimum across the build floor, cached policy and release metadata. */
    private fun minimumAboveInstalled(vararg extra: Int?): Int? {
        if (installedVersionCode <= 0) return null
        val candidates = buildList {
            add(config.minimumVersionCodeFloor)
            extra.filterNotNull().forEach { add(it) }
        }
        val minimum = candidates.filter { it > 0 }.maxOrNull() ?: return null
        return minimum.takeIf { it > installedVersionCode }
    }

    private fun StoredUpdateState.cachedMandatoryUpdate(minimum: Int): AvailableUpdate? {
        val version = mandatoryVersion?.takeIf { it.isNotBlank() } ?: return null
        val url = mandatoryDownloadUrl
            ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: return null
        val sha = mandatorySha256
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.matches(Regex("^[0-9a-f]{64}$")) }
            ?: return null
        return AvailableUpdate(
            version = version,
            minimumVersion = null,
            downloadUrl = url,
            releaseNotes = mandatoryReleaseNotes.orEmpty(),
            mandatory = true,
            sha256 = sha,
            publishedAt = null,
            minimumVersionCode = minimum,
        )
    }

    fun shutdownLoop() {
        loopJob?.cancel()
        loopJob = null
        started = false
    }

    private fun validateAvailable(
        manifest: UpdateManifest,
        latest: SemanticVersion,
        minimum: SemanticVersion?,
        minimumVersionCode: Int?,
    ): AvailableUpdate {
        val downloadUrl = manifest.downloadUrl
            ?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: throw UpdateException("The update has no HTTPS download URL.")
        if (installerExtensionFor(downloadUrl, config.installerExtensions) == null) {
            throw UpdateException(unsupportedInstallerMessage())
        }
        val sha = manifest.sha256
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.matches(Regex("^[0-9a-f]{64}$")) }
            ?: throw UpdateException("The update has no valid SHA-256 checksum.")
        return AvailableUpdate(
            version = latest.toString(),
            minimumVersion = minimum?.toString(),
            downloadUrl = downloadUrl,
            releaseNotes = manifest.releaseNotes.trim(),
            mandatory = manifest.mandatory || (minimum != null && currentVersion!! < minimum) ||
                minimumVersionCode != null,
            sha256 = sha,
            publishedAt = manifest.publishedAt?.takeIf { it.isNotBlank() },
            minimumVersionCode = minimumVersionCode,
        )
    }

    internal suspend fun recoverInstallResult() {
        val result = runCatching { stateStore.readInstallResult() }.getOrNull() ?: return
        runCatching { stateStore.clearInstallResult() }
        val target = SemanticVersion.parseOrNull(result.targetVersion)
        val installed = currentVersion
        if (result.succeeded && target != null && installed != null && installed >= target) {
            if (result.installerPath.isNotBlank()) installer.discard(result.installerPath)
            _state.value = _state.value.copy(
                phase = UpdatePhase.INSTALLED,
                available = null,
                message = "Updated to ReVibe ${result.targetVersion}.",
                progress = null,
                notify = true,
            )
        } else if (result.succeeded) {
            _state.value = _state.value.copy(
                phase = UpdatePhase.ERROR,
                message = "The installer finished, but ReVibe is still version ${config.currentVersion}.",
                progress = null,
                notify = true,
            )
        } else {
            val detail = result.message
                .takeIf { it.isNotBlank() }
                ?: "No installer detail was provided."
            _state.value = _state.value.copy(
                phase = UpdatePhase.ERROR,
                message = "Installation did not complete (exit code ${result.exitCode}). $detail",
                progress = null,
                notify = true,
            )
        }
    }

    private fun unsupportedInstallerMessage(): String =
        if (config.installerExtensions == listOf("exe", "msi")) {
            "This release does not provide a Windows EXE or MSI installer."
        } else {
            "This release does not provide a supported installer " +
                "(${config.installerExtensions.joinToString(", ") { it.uppercase() }})."
        }

    private fun Boolean?.orFalse(): Boolean = this == true

    private companion object {
        const val MAX_MANIFEST_BYTES = 1_000_000
        val BUSY_PHASES = setOf(
            UpdatePhase.CHECKING,
            UpdatePhase.DOWNLOADING,
            UpdatePhase.VERIFYING,
            UpdatePhase.INSTALLING,
        )
    }
}

/** Returns the supported installer extension, or null for an unsafe or unsupported URL. */
internal fun windowsInstallerExtension(url: String): String? =
    installerExtensionFor(url, listOf("exe", "msi"))

internal fun installerExtensionFor(url: String, extensions: List<String>): String? {
    val path = url.substringBefore('?').substringBefore('#')
    return extensions.firstOrNull { path.endsWith(".$it", ignoreCase = true) }
}
