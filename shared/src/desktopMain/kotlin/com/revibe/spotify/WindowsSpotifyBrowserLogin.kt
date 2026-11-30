/*
 * Ported from Metrolist's desktop SpotifyLoginDialog / metro-wv2-helper (GPL-3.0),
 * commit 647341a. Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Runs the bundled WebView2 helper, which opens Spotify's own login page in a
 * private Edge profile and prints `{"spotifyCookie":"..."}` on success. The
 * helper process is killed if the caller is cancelled.
 */
class WindowsSpotifyBrowserLogin : SpotifyBrowserLogin {
    override val isAvailable: Boolean
        get() = isWindows && resolveHelper() != null

    override suspend fun signIn(): SpotifyBrowserSession? {
        val helper =
            resolveHelper()
                ?: throw SpotifyAuthException(
                    "The Spotify sign-in helper is missing. Rebuild the desktop app so revibe-wv2-helper.exe is packaged.",
                )
        val output = runHelper(helper)
        if (output.isBlank()) return null
        val session = spotifyBrowserSessionFromHelperPayload(output)
        if (session == null) {
            throw SpotifyAuthException(
                "The Spotify sign-in window closed without returning a web-player session. Try signing in again.",
            )
        }
        return session
    }

    private suspend fun runHelper(helper: File): String =
        withContext(Dispatchers.IO) {
            val process =
                try {
                    ProcessBuilder(helper.absolutePath)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                } catch (error: Exception) {
                    throw SpotifyAuthException("Could not open the Spotify sign-in window.", error)
                }
            try {
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { process.destroyForcibly() }
                    try {
                        val bytes = process.inputStream.use { it.readNBytes(MAX_OUTPUT_BYTES + 1) }
                        val exitCode = process.waitFor()
                        when {
                            bytes.size > MAX_OUTPUT_BYTES ->
                                continuation.resumeWithException(
                                    SpotifyAuthException("The Spotify sign-in helper returned too much data."),
                                )

                            exitCode != 0 ->
                                continuation.resumeWithException(
                                    SpotifyAuthException("The Spotify sign-in window could not start."),
                                )

                            else -> continuation.resume(bytes.decodeToString().trim())
                        }
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }

    private fun resolveHelper(): File? {
        System.getenv("REVIBE_SPOTIFY_HELPER")
            ?.takeIf(String::isNotBlank)
            ?.let(::File)
            ?.takeIf(File::isFile)
            ?.let { return it }

        val resources = System.getProperty("compose.application.resources.dir")?.let(::File)
        val workingDir = File(System.getProperty("user.dir").orEmpty())
        val roots = listOfNotNull(workingDir, workingDir.parentFile?.takeIf(File::isDirectory))
        val candidates =
            buildList {
                resources?.let {
                    // Prefer the freshly copied helper; older packaged builds
                    // also left a cookie-only copy under windows/.
                    add(File(it, "revibe-wv2-helper.exe"))
                    add(File(it, "windows/revibe-wv2-helper.exe"))
                }
                roots.forEach { root ->
                    add(File(root, "build/spotifyHelperResources/revibe-wv2-helper.exe"))
                    add(File(root, "build/spotifyHelperResources/windows/revibe-wv2-helper.exe"))
                    add(File(root, "desktopApp/build/spotifyHelperResources/revibe-wv2-helper.exe"))
                    add(File(root, "desktopApp/build/spotifyHelperResources/windows/revibe-wv2-helper.exe"))
                    add(File(root, "build/wv2-helper/publish/revibe-wv2-helper.exe"))
                    add(File(root, "desktopApp/build/wv2-helper/publish/revibe-wv2-helper.exe"))
                    add(File(root, "wv2-helper/bin/Release/net10.0-windows/win-x64/revibe-wv2-helper.exe"))
                    add(
                        File(
                            root,
                            "desktopApp/wv2-helper/bin/Release/net10.0-windows/win-x64/revibe-wv2-helper.exe",
                        ),
                    )
                }
            }
        return candidates.firstOrNull(File::isFile)
    }

    private companion object {
        const val MAX_OUTPUT_BYTES = 1024 * 1024

        val isWindows: Boolean
            get() = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
    }
}
