package com.revibe.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteUpdatePolicyTest {
    private val sha = "b".repeat(64)
    private val githubUrl =
        "https://github.com/thedutchman33/revibe/releases/download/v1.7.3/Revibe-1.7.3.apk"

    @Test
    fun `no policy leaves the release manifest untouched`() {
        val manifest = manifest()
        assertEquals(manifest, manifest.mergedWith(null))
    }

    @Test
    fun `disabled policy cannot force or replace a release`() {
        val merged = manifest().mergedWith(
            RemoteUpdatePolicy(
                policyEnabled = false,
                minimumSupportedVersionCode = 10_703,
                latestVersion = "1.7.4",
                downloadUrl = "https://example.test/Revibe-1.7.4.apk",
                sha256 = sha,
            ),
        )
        assertNull(merged.minimumVersionCode)
        assertEquals("1.7.3", merged.latestVersion)
        assertEquals(githubUrl, merged.downloadUrl)
    }

    @Test
    fun `enabled policy raises the minimum and keeps the GitHub APK`() {
        val merged = manifest().mergedWith(
            RemoteUpdatePolicy(
                policyEnabled = true,
                minimumSupportedVersionCode = 10_703,
                minimumSupportedVersion = "1.7.3",
            ),
        )
        assertEquals(10_703, merged.minimumVersionCode)
        assertEquals(githubUrl, merged.downloadUrl)
        assertEquals(sha, merged.sha256)
    }

    @Test
    fun `the higher of release metadata and server policy wins`() {
        val merged = manifest(minimumCode = 10_704).mergedWith(
            RemoteUpdatePolicy(policyEnabled = true, minimumSupportedVersionCode = 10_703),
        )
        assertEquals(10_704, merged.minimumVersionCode)
    }

    @Test
    fun `server release replaces an older GitHub asset`() {
        val merged = manifest().mergedWith(
            RemoteUpdatePolicy(
                policyEnabled = true,
                minimumSupportedVersionCode = 10_703,
                latestVersion = "1.7.4",
                latestVersionCode = 10_704,
                downloadUrl = "https://example.test/Revibe-1.7.4.apk",
                releaseNotes = "Critical fixes.",
                sha256 = sha,
            ),
        )
        assertEquals("1.7.4", merged.latestVersion)
        assertEquals("https://example.test/Revibe-1.7.4.apk", merged.downloadUrl)
        assertEquals("Critical fixes.", merged.releaseNotes)
        assertEquals(10_703, merged.minimumVersionCode)
    }

    @Test
    fun `a server release without a valid checksum is ignored`() {
        val merged = manifest().mergedWith(
            RemoteUpdatePolicy(
                policyEnabled = true,
                minimumSupportedVersionCode = 10_703,
                latestVersion = "1.7.4",
                downloadUrl = "https://example.test/Revibe-1.7.4.apk",
                sha256 = "not-a-hash",
                releaseNotes = "Untrusted.",
            ),
        )
        assertEquals("1.7.3", merged.latestVersion)
        assertEquals(githubUrl, merged.downloadUrl)
        assertEquals(sha, merged.sha256)
        assertEquals(10_703, merged.minimumVersionCode)
    }

    @Test
    fun `a server release older than GitHub is ignored`() {
        val merged = manifest().mergedWith(
            RemoteUpdatePolicy(
                policyEnabled = true,
                latestVersion = "1.7.0",
                downloadUrl = "https://example.test/Revibe-1.7.0.apk",
                sha256 = sha,
            ),
        )
        assertEquals("1.7.3", merged.latestVersion)
        assertEquals(githubUrl, merged.downloadUrl)
    }

    @Test
    fun `policy can stand in for an unreachable release feed`() {
        val manifest = RemoteUpdatePolicy(
            policyEnabled = true,
            minimumSupportedVersionCode = 10_703,
            minimumSupportedVersion = "1.7.3",
            latestVersion = "1.7.3",
            latestVersionCode = 10_703,
            downloadUrl = githubUrl,
            releaseNotes = "Security fixes.",
            sha256 = sha,
        ).toManifestOrNull()

        assertEquals("1.7.3", manifest?.latestVersion)
        assertEquals(10_703, manifest?.minimumVersionCode)
        assertEquals(githubUrl, manifest?.downloadUrl)
        assertEquals(sha, manifest?.sha256)
        assertNull(RemoteUpdatePolicy(policyEnabled = true).toManifestOrNull())
    }

    private fun manifest(minimumCode: Int? = null) = UpdateManifest(
        latestVersion = "1.7.3",
        minimumVersion = "0.0.0",
        minimumVersionCode = minimumCode,
        downloadUrl = githubUrl,
        releaseNotes = "Release notes.",
        mandatory = false,
        sha256 = sha,
    )
}
