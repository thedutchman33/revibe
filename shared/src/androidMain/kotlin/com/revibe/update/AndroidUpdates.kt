package com.revibe.update

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.revibe.RevibeBuildInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android updates read the same static release manifest as the desktop app:
 * `releases/latest/download/update-manifest.json`. The release workflow writes
 * the APK URL and SHA-256 into it next to the Windows installer fields.
 *
 * The GitHub REST API this class used before allows only 60 unauthenticated
 * requests per hour per IP address, and a shared carrier NAT or repeated
 * retries exhausted it with `403 API rate limit exceeded`. Release assets are
 * served from GitHub's CDN and do not use that quota, so a URL that only ever
 * fetches this one file cannot be rate-limited the same way.
 */
internal class AndroidUpdateManifestClient(
    private val currentVersion: String,
    private val policyClient: AndroidServerPolicyClient? = null,
) : UpdateManifestClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun fetch(url: String): String {
        require(url.startsWith("https://", ignoreCase = true)) { "Update checks require HTTPS." }
        val policy = policyClient?.fetch()
        // GitHub Releases and Supabase fail independently: either source alone
        // keeps a check working, and the cached policy still gates the app.
        val release = runCatching { fetchRelease(url) }
        val manifest = release.getOrNull() ?: policy?.toManifestOrNull()
            ?: throw release.exceptionOrNull()
            ?: UpdateException("Update checks are unavailable.")
        return Json.encodeToString(UpdateManifest.serializer(), manifest.mergedWith(policy))
    }

    private fun fetchRelease(url: String): UpdateManifest {
        val body = httpGet(url)
        val release = runCatching { json.decodeFromString<ReleaseManifest>(body) }
            .getOrElse { throw UpdateException("The update manifest is not valid JSON.", it) }
        val tag = release.latestVersion.trim().removePrefix("v")
        if (tag.isEmpty()) throw UpdateException("The update manifest has no version.")

        val latest = SemanticVersion.parseOrNull(tag)
            ?: throw UpdateException("The update manifest has an invalid version: $tag")
        val installed = SemanticVersion.parseOrNull(currentVersion)
            ?: throw UpdateException("This build has an invalid version number.")
        val isNewer = latest > installed
        val apkUrl = release.androidDownloadUrl.orEmpty().trim()
        val apkSha = release.androidSha256.orEmpty().trim().lowercase()
        // An older or equal release needs no artefact; the service reports up to date.
        if (isNewer && (apkUrl.isBlank() || !apkSha.matches(HEX64))) {
            throw UpdateException("The latest release (v$tag) has no Android APK yet.")
        }

        return UpdateManifest(
            latestVersion = tag,
            minimumVersionCode = release.minimumVersionCode?.takeIf { it > 0 },
            downloadUrl = apkUrl.takeIf { isNewer },
            releaseNotes = release.releaseNotes.orEmpty().take(8_000),
            mandatory = false,
            sha256 = apkSha.takeIf { isNewer },
        )
    }

    private fun httpGet(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Revibe-Android/$currentVersion")
        }
        try {
            val code = connection.responseCode
            if (code in 200..299) {
                return connection.inputStream.bufferedReader().use { it.readText() }
            }
            if (code == 403 || code == 429) {
                // GitHub sends X-RateLimit-Reset (epoch seconds) on the REST API
                // and Retry-After on the CDN. Show a time instead of raw JSON.
                val resetSeconds = connection.getHeaderField("X-RateLimit-Reset")
                    ?.trim()?.toLongOrNull()
                val retryAfterSeconds = connection.getHeaderField("Retry-After")
                    ?.trim()?.toLongOrNull()
                val retryAt = when {
                    resetSeconds != null && resetSeconds > 0L -> resetSeconds * 1_000L
                    retryAfterSeconds != null && retryAfterSeconds > 0L ->
                        System.currentTimeMillis() + retryAfterSeconds * 1_000L
                    else -> null
                }
                val at = retryAt?.let { formatTime(it) }
                throw UpdateException(
                    if (at != null) {
                        "GitHub is limiting update checks right now. Try again after $at."
                    } else {
                        "GitHub is limiting update checks right now. Try again later."
                    },
                )
            }
            val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw UpdateException(
                "GitHub returned $code while checking for updates. ${detail.take(200)}".trim(),
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun formatTime(epochMillis: Long): String = runCatching {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMillis))
    }.getOrNull() ?: "later"

    private companion object {
        val HEX64 = Regex("^[0-9a-f]{64}$")
    }
}

/**
 * Public Edge Function that carries the server-controlled minimum. It needs no
 * session, so guests receive the same policy as signed-in accounts. Any failure
 * returns null and the caller keeps using GitHub metadata plus the cached
 * policy, so a Supabase outage can never unlock the gate.
 */
internal class AndroidServerPolicyClient(
    private val endpoint: String,
    private val currentVersion: String,
    private val installedVersionCode: Int,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetch(): RemoteUpdatePolicy? = withContext(Dispatchers.IO) {
        // A debug build reports code 0 and is never subject to the gate, so it
        // has nothing to ask the policy for.
        if (installedVersionCode <= 0 || !endpoint.startsWith("https://", ignoreCase = true)) {
            return@withContext null
        }
        runCatching { request() }.getOrNull()
    }

    private fun request(): RemoteUpdatePolicy {
        val body = Json.encodeToString(
            PolicyRequest.serializer(),
            PolicyRequest(
                platform = "android",
                versionName = currentVersion,
                versionCode = installedVersionCode,
            ),
        )
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Revibe-Android/$currentVersion")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) throw UpdateException("Version policy returned HTTP $code.")
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            if (text.length > MAX_POLICY_BYTES) {
                throw UpdateException("The version policy response was too large.")
            }
            return json.decodeFromString(RemoteUpdatePolicy.serializer(), text)
        } finally {
            connection.disconnect()
        }
    }

    @Serializable
    private data class PolicyRequest(
        val platform: String,
        val versionName: String,
        val versionCode: Int,
    )

    private companion object {
        const val MAX_POLICY_BYTES = 16_000
    }
}

/** Shape of the release workflow's `update-manifest.json`. */
@Serializable
private data class ReleaseManifest(
    val latestVersion: String,
    val releaseNotes: String? = null,
    val androidDownloadUrl: String? = null,
    val androidSha256: String? = null,
    val minimumVersionCode: Int? = null,
)

internal class AndroidUpdateDownloader : UpdateDownloader {
    override suspend fun download(
        url: String,
        destinationPath: String,
        onProgress: (Long, Long?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        require(url.startsWith("https://", ignoreCase = true)) { "Update downloads require HTTPS." }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 45_000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Revibe-Android")
        }
        val destination = File(destinationPath)
        val part = File("$destinationPath.part")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw UpdateException("The APK download failed with HTTP $code.")
            val total = connection.contentLengthLong.takeIf { it > 0L }
            destination.parentFile?.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        received += read
                        onProgress(received, total)
                    }
                }
            }
            if (part.length() <= 0L) throw UpdateException("The APK download was empty.")
            if (!part.renameTo(destination)) {
                part.copyTo(destination, overwrite = true)
                part.delete()
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (error: Exception) {
            part.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }
}

internal object AndroidUpdateHasher : UpdateFileHasher {
    override suspend fun sha256(path: String): String? = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.isFile) return@withContext null
        runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }
}

/**
 * Android has no Authenticode, but the package manager verifies the APK signing
 * certificate against the installed app during installation. The SHA-256 check
 * above still guards the transfer, so this pin is satisfied by the platform.
 */
internal object AndroidPublisherVerifier : PublisherVerifier {
    override suspend fun verify(path: String, expectedPublisher: String) =
        PublisherCheck(PublisherStatus.VALID, message = "APK signature is verified by Android.")
}

internal class AndroidUpdateInstaller(private val context: Context) : UpdateInstaller {
    override suspend fun launch(installerPath: String, targetVersion: String): InstallHandoff =
        withContext(Dispatchers.Main) {
            val file = File(installerPath)
            if (!file.isFile) {
                return@withContext InstallHandoff(false, "The downloaded APK is missing.")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                return@withContext InstallHandoff(
                    false,
                    "Allow Revibe to install unknown apps, then tap Install update again.",
                )
            }
            val uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            }.getOrNull() ?: return@withContext InstallHandoff(false, "The APK could not be shared with the installer.")
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching { context.startActivity(intent) }.isSuccess
            if (launched) {
                InstallHandoff(true)
            } else {
                InstallHandoff(false, "No package installer is available on this device.")
            }
        }

    override suspend fun discard(installerPath: String) {
        runCatching { File(installerPath).delete() }
    }
}

const val ANDROID_UPDATE_MANIFEST_URL =
    "https://github.com/thedutchman33/revibe/releases/latest/download/update-manifest.json"

/** Path of the public policy function on the Supabase project. */
internal const val ANDROID_VERSION_CHECK_PATH = "/functions/v1/android-version-check"

/**
 * Installed builds below this versionCode must update before the app opens.
 * 1.7.3 => 1*10_000 + 7*100 + 3 = 10_703. Raise only when the minimum changes;
 * the release manifest can raise it remotely without waiting for an app update.
 */
const val ANDROID_MINIMUM_SUPPORTED_VERSION_CODE = 10_703

/** One construction path for the UI and the background update worker. */
internal fun createAndroidUpdateService(
    context: Context,
    scope: CoroutineScope,
): UpdateService {
    val updatesDirectory = File(context.cacheDir, "updates").apply { mkdirs() }
    // Development builds use a placeholder version and must stay usable; the
    // mandatory gate is a production policy only.
    val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val installedCode = if (debuggable) {
        0
    } else {
        runCatching {
            PackageInfoCompat.getLongVersionCode(
                context.packageManager.getPackageInfo(context.packageName, 0),
            ).toInt()
        }.getOrDefault(0)
    }
    return UpdateService(
        config = UpdateConfig(
            currentVersion = RevibeBuildInfo.version,
            currentVersionCode = installedCode,
            minimumVersionCodeFloor = if (debuggable) 0 else ANDROID_MINIMUM_SUPPORTED_VERSION_CODE,
            manifestUrl = ANDROID_UPDATE_MANIFEST_URL,
            publisher = "",
            updatesDirectory = updatesDirectory.absolutePath,
            allowUnsignedInstaller = true,
            installerExtensions = listOf("apk"),
        ),
        manifestClient = AndroidUpdateManifestClient(
            currentVersion = RevibeBuildInfo.version,
            policyClient = RevibeBuildInfo.supabaseUrl
                .trim()
                .trimEnd('/')
                .takeIf { it.startsWith("https://", ignoreCase = true) && it.isNotBlank() }
                ?.let { base ->
                    AndroidServerPolicyClient(
                        endpoint = base + ANDROID_VERSION_CHECK_PATH,
                        currentVersion = RevibeBuildInfo.version,
                        installedVersionCode = installedCode,
                    )
                },
        ),
        downloader = AndroidUpdateDownloader(),
        hasher = AndroidUpdateHasher,
        publisherVerifier = AndroidPublisherVerifier,
        installer = AndroidUpdateInstaller(context),
        stateStore = AndroidUpdateStateStore(context),
        scope = scope,
    )
}

internal class AndroidUpdateStateStore(context: Context) : UpdateStateStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("revibe_updates", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun load(): StoredUpdateState = withContext(Dispatchers.IO) {
        val raw = prefs.getString(KEY_STATE, null) ?: return@withContext StoredUpdateState()
        runCatching { json.decodeFromString(StoredUpdateState.serializer(), raw) }
            .getOrDefault(StoredUpdateState())
    }

    override suspend fun save(state: StoredUpdateState) = withContext(Dispatchers.IO) {
        prefs.edit()
            .putString(KEY_STATE, json.encodeToString(StoredUpdateState.serializer(), state))
            .apply()
    }

    // The package installer replaces the process; there is no helper exit code.
    override suspend fun readInstallResult(): InstallResult? = null

    override suspend fun clearInstallResult() = Unit

    private companion object {
        const val KEY_STATE = "state"
    }
}
