package com.revibe.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.revibe.RevibeBuildInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Android updates come from the same GitHub releases as the desktop build, but
 * pick the `.apk` asset instead of the Windows installer. The release API is
 * read directly so a release with no Android artefact fails loudly rather than
 * downloading a Windows EXE.
 */
internal class AndroidUpdateManifestClient(
    private val currentVersion: String,
) : UpdateManifestClient {
    override suspend fun fetch(url: String): String {
        require(url.startsWith("https://", ignoreCase = true)) { "Update checks require HTTPS." }
        val body = httpGet(url, REPOSITORY_ACCEPT)
        val release = Json.parseToJsonElement(body).jsonObject
        val tag = release["tag_name"]?.jsonPrimitive?.content?.removePrefix("v")
            ?: throw UpdateException("The latest release has no version tag.")
        val notes = release["body"]?.jsonPrimitive?.content.orEmpty()
        val assets = release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }

        val apk = assets.firstOrNull { asset ->
            val name = asset["name"]?.jsonPrimitive?.content.orEmpty()
            name.endsWith(".apk", ignoreCase = true)
        }
        // An older or equal release needs no artefact; the service reports up to date.
        val isNewer = runCatching {
            SemanticVersion.parse(tag) > SemanticVersion.parse(currentVersion)
        }.getOrDefault(false)
        if (apk == null && isNewer) {
            throw UpdateException("The latest release (v$tag) has no Android APK yet.")
        }

        val downloadUrl = apk?.get("browser_download_url")?.jsonPrimitive?.content.orEmpty()
        val sha = if (apk != null) resolveApkHash(apk, assets) else null
        if (apk != null && sha == null) {
            throw UpdateException("Release v$tag has no SHA-256 for its Android APK.")
        }
        val manifest = UpdateManifest(
            latestVersion = tag,
            downloadUrl = downloadUrl.takeIf { it.isNotBlank() },
            releaseNotes = notes.take(8_000),
            mandatory = false,
            sha256 = sha,
        )
        return Json.encodeToString(UpdateManifest.serializer(), manifest)
    }

    /** GitHub exposes `digest` on newer releases; fall back to SHA256SUMS.txt. */
    private fun resolveApkHash(apk: JsonObject, assets: List<JsonObject>): String? {
        val digest = apk["digest"]?.jsonPrimitive?.content
            ?.removePrefix("sha256:")
            ?.lowercase()
            ?.takeIf { it.matches(HEX64) }
        if (digest != null) return digest

        val apkName = apk["name"]?.jsonPrimitive?.content ?: return null
        val sumsUrl = assets.firstOrNull {
            it["name"]?.jsonPrimitive?.content.equals("SHA256SUMS.txt", ignoreCase = true)
        }?.get("browser_download_url")?.jsonPrimitive?.content ?: return null
        val sums = runCatching { httpGet(sumsUrl, "text/plain") }.getOrNull() ?: return null
        return sums.lineSequence()
            .map { it.trim().split(Regex("\\s+"), limit = 2) }
            .firstOrNull { parts ->
                parts.size == 2 && parts[0].matches(HEX64) &&
                    parts[1].trimStart('*').endsWith(apkName.substringAfterLast('/'))
            }
            ?.get(0)
            ?.lowercase()
    }

    private fun httpGet(url: String, accept: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Revibe-Android/$currentVersion")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw UpdateException("GitHub returned $code while checking for updates. ${detail.take(200)}".trim())
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val REPOSITORY_ACCEPT = "application/vnd.github+json"
        val HEX64 = Regex("^[0-9a-f]{64}$")
    }
}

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
    "https://api.github.com/repos/thedutchman33/revibe/releases/latest"

/** One construction path for the UI and the background update worker. */
internal fun createAndroidUpdateService(
    context: Context,
    scope: CoroutineScope,
): UpdateService {
    val updatesDirectory = File(context.cacheDir, "updates").apply { mkdirs() }
    return UpdateService(
        config = UpdateConfig(
            currentVersion = RevibeBuildInfo.version,
            manifestUrl = ANDROID_UPDATE_MANIFEST_URL,
            publisher = "",
            updatesDirectory = updatesDirectory.absolutePath,
            allowUnsignedInstaller = true,
            installerExtensions = listOf("apk"),
        ),
        manifestClient = AndroidUpdateManifestClient(RevibeBuildInfo.version),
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
