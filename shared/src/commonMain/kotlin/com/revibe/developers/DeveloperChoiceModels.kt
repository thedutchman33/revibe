package com.revibe.developers

import com.revibe.model.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One track inside a published playlist. The server stores a sanitized snapshot
 * with no stream URL and no local path; [track] is exactly the playable metadata
 * the existing player resolves against YouTube Music.
 */
@Serializable
data class DeveloperChoiceTrack(
    @SerialName("entry_id") val entryId: String = "",
    @SerialName("track_id") val trackId: String = "",
    val position: Int = 0,
    val track: Track,
)

/** A playlist the administrator published to the public Developer's Choice shelf. */
@Serializable
data class DeveloperChoicePlaylist(
    val id: String,
    @SerialName("playlist_id") val playlistId: String? = null,
    val title: String = "",
    val description: String = "",
    @SerialName("artwork_url") val artworkUrl: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
    val published: Boolean = true,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("dev_choice_tracks") val rows: List<DeveloperChoiceTrack> = emptyList(),
) {
    val tracks: List<Track> get() = rows.sortedBy { it.position }.map { it.track }
    val artwork: String? get() = artworkUrl?.takeIf { it.isNotBlank() } ?: tracks.firstOrNull()?.artworkUrl
    val trackCount: Int get() = rows.size
}

/** Admin Mode notification history row; counts come from real delivery attempts. */
@Serializable
data class PushNotificationRecord(
    val id: String,
    val title: String = "",
    val body: String = "",
    val route: String? = null,
    val audience: String = "all",
    val status: String = "queued",
    @SerialName("recipient_count") val recipientCount: Int = 0,
    @SerialName("success_count") val successCount: Int = 0,
    @SerialName("failure_count") val failureCount: Int = 0,
    @SerialName("last_error") val lastError: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("sent_at") val sentAt: String? = null,
)

/**
 * A selectable push target: either a signed-in account (all its enabled
 * devices) or one guest installation. Guest rows have no user id and are
 * addressed by [deviceId]. No FCM token ever reaches the client.
 */
@Serializable
data class PushRecipient(
    @SerialName("target_kind") val kind: String = "account",
    @SerialName("user_id") val userId: String? = null,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("label") val label: String = "",
    val email: String = "",
    @SerialName("device_count") val deviceCount: Int = 0,
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
) {
    val isGuest: Boolean get() = kind == "guest"
    val targetKey: String get() = if (isGuest) "guest:$deviceId" else "account:${userId.orEmpty()}"
    val displayName: String get() = label.ifBlank {
        email.ifBlank { if (isGuest) "Guest device" else userId.orEmpty() }
    }
    val canReceive: Boolean get() = if (isGuest) deviceId.isNotBlank() else !userId.isNullOrBlank()
}

/** One Android install reported to Admin Mode, signed in or guest. */
@Serializable
data class AndroidDevice(
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    @SerialName("user_id") val userId: String? = null,
    val email: String = "",
) {
    val signedIn: Boolean get() = userId != null
    val label: String get() = deviceName.ifBlank { "Android device" }
}

/** One selectable destination for an admin notification. */
data class AdminNotificationDestination(
    val label: String,
    val route: String,
)

data class PublishResult(val publicationId: String, val publishedTracks: Int)

/** Result of one Edge Function delivery call. [recipients] is the eligible device count. */
@Serializable
data class DeliverySummary(
    val sent: Int = 0,
    val failed: Int = 0,
    val recipients: Int = 0,
    val message: String? = null,
    val error: String? = null,
)

class DeveloperChoiceException(
    message: String,
    val statusCode: Int = 0,
    cause: Throwable? = null,
) : Exception(message, cause) {
    val isUnauthorized: Boolean get() = statusCode == 401 || statusCode == 403
}
