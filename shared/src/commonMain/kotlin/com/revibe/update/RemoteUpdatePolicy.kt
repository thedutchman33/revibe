package com.revibe.update

import kotlinx.serialization.Serializable

/**
 * Response of the public `android-version-check` Edge Function. The function is
 * unauthenticated so guests and signed-in users receive the same policy; it
 * never carries a Supabase key.
 *
 * [policyEnabled] is a hard switch: a disabled policy is advisory, so an
 * administrator can pause enforcement without changing the APK. The client
 * never trusts [policyEnabled] alone either: the effective minimum is still a
 * versionCode compared with the installed package.
 */
@Serializable
data class RemoteUpdatePolicy(
    val policyEnabled: Boolean = false,
    val minimumSupportedVersion: String? = null,
    val minimumSupportedVersionCode: Int = 0,
    val latestVersion: String? = null,
    val latestVersionCode: Int? = null,
    val downloadUrl: String? = null,
    val releaseNotes: String? = null,
    val sha256: String? = null,
) {
    /**
     * The server row as a manifest, used when GitHub is unreachable but the
     * policy endpoint still answers. A release name is required; the download
     * fields may be absent and are then supplied by the release manifest.
     */
    internal fun toManifestOrNull(): UpdateManifest? {
        val version = latestVersion?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() }
            ?: return null
        return UpdateManifest(
            latestVersion = version,
            minimumVersionCode = minimumSupportedVersionCode.takeIf { policyEnabled && it > 0 },
            downloadUrl = downloadUrl?.trim()?.takeIf { it.isHttpsApk() },
            releaseNotes = releaseNotes.orEmpty(),
            sha256 = sha256?.trim()?.lowercase()?.takeIf { it.matches(SHA256_HEX) },
        )
    }
}

/**
 * Merges the remote policy into a release manifest. The minimum is the larger
 * of the two versionCodes so a lower or malformed server value can never unlock
 * an install that release metadata already blocks (and vice versa).
 *
 * A server release replaces the GitHub asset only when it is at least as new
 * and both its URL and SHA-256 are valid; otherwise the GitHub release stays
 * authoritative. Playlists, sessions and local files are untouched: this only
 * chooses which APK the user is offered.
 */
internal fun UpdateManifest.mergedWith(policy: RemoteUpdatePolicy?): UpdateManifest {
    if (policy == null) return this

    val enforcedMinimum = if (policy.policyEnabled) policy.minimumSupportedVersionCode else 0
    val minimumCode = maxOf(minimumVersionCode ?: 0, enforcedMinimum).takeIf { it > 0 }

    val serverLatest = policy.latestVersion
        ?.trim()
        ?.removePrefix("v")
        ?.let(SemanticVersion::parseOrNull)
    val localLatest = SemanticVersion.parseOrNull(latestVersion)
    val serverUrl = policy.downloadUrl?.trim()?.takeIf { it.isHttpsApk() }
    val serverSha = policy.sha256?.trim()?.lowercase()?.takeIf { it.matches(SHA256_HEX) }

    val adoptServerRelease = policy.policyEnabled &&
        serverLatest != null &&
        serverUrl != null &&
        serverSha != null &&
        (localLatest == null || serverLatest >= localLatest)
    if (!adoptServerRelease) {
        return copy(minimumVersionCode = minimumCode)
    }
    return copy(
        latestVersion = serverLatest.toString(),
        minimumVersionCode = minimumCode,
        downloadUrl = serverUrl,
        sha256 = serverSha,
        releaseNotes = policy.releaseNotes?.takeIf { it.isNotBlank() } ?: releaseNotes,
    )
}

private fun String.isHttpsApk(): Boolean =
    startsWith("https://", ignoreCase = true) &&
        substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)

private val SHA256_HEX = Regex("^[0-9a-f]{64}$")
