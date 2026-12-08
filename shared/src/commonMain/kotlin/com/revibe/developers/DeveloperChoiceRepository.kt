package com.revibe.developers

import com.revibe.account.CloudConfig
import com.revibe.account.StoredSession
import com.revibe.model.Playlist
import com.revibe.model.PlaylistTrackEntry
import com.revibe.platform.currentTimeMillis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single source of truth for the public Developer's Choice shelf. The list is
 * backend-driven for everyone, including signed-out guests. A short in-memory
 * TTL avoids hammering the API while still picking up admin edits quickly; every
 * publish, reorder or unpublish forces an immediate refresh.
 */
class DeveloperChoiceRepository(
    private val api: DeveloperChoiceApi,
    val config: CloudConfig,
    private val now: () -> Long = { currentTimeMillis() },
) {
    private val mutex = Mutex()
    private val _published = MutableStateFlow<List<DeveloperChoicePlaylist>>(emptyList())
    val published: StateFlow<List<DeveloperChoicePlaylist>> = _published.asStateFlow()

    private var lastLoadedAt = 0L

    val isConfigured: Boolean get() = config.isConfigured

    /** Returns the cached list immediately; fetches when missing or older than the TTL. */
    suspend fun refresh(force: Boolean = false): List<DeveloperChoicePlaylist> {
        if (!config.isConfigured) return _published.value
        return mutex.withLock {
            val age = now() - lastLoadedAt
            if (!force && lastLoadedAt > 0 && age in 0..CACHE_TTL_MS) return@withLock _published.value
            runCatching { api.loadPublished() }
                .onSuccess { fresh ->
                    _published.value = fresh
                    lastLoadedAt = now()
                }
                .onFailure { error ->
                    // Keep the last good shelf instead of blanking Home on a flaky network.
                    lastError = error.message
                }
            _published.value
        }
    }

    /** Admin-only snapshot, including unpublished rows. */
    suspend fun loadForAdmin(session: StoredSession): List<DeveloperChoicePlaylist> {
        val all = api.loadAll(session)
        lastLoadedAt = now()
        _published.value = all.filter { it.published }
        return all
    }

    suspend fun publish(
        session: StoredSession,
        playlist: Playlist,
        entries: List<PlaylistTrackEntry>,
        title: String,
        description: String,
        artworkUrl: String?,
    ): PublishResult {
        val eligible = entries.count { entry ->
            entry.track.source.name == "YOUTUBE_MUSIC" && entry.track.id.isNotBlank()
        }
        if (eligible == 0) {
            throw DeveloperChoiceException("This playlist has no playable online tracks to publish.", 0)
        }
        val id = api.publish(session, playlist.id, title, description, artworkUrl)
        refresh(force = true)
        return PublishResult(publicationId = id, publishedTracks = eligible)
    }

    suspend fun update(
        session: StoredSession,
        publication: DeveloperChoicePlaylist,
        title: String,
        description: String,
        artworkUrl: String?,
    ) {
        api.updatePublication(session, publication.id, title, description, artworkUrl, null)
        refresh(force = true)
    }

    suspend fun setPublished(session: StoredSession, publication: DeveloperChoicePlaylist, published: Boolean) {
        api.setPublished(session, publication.id, published)
        refresh(force = true)
    }

    suspend fun remove(session: StoredSession, publication: DeveloperChoicePlaylist) {
        api.deletePublication(session, publication.id)
        refresh(force = true)
    }

    suspend fun move(session: StoredSession, publications: List<DeveloperChoicePlaylist>, id: String, delta: Int) {
        val ordered = publications.sortedBy { it.sortOrder }.toMutableList()
        val index = ordered.indexOfFirst { it.id == id }
        if (index < 0) return
        val target = (index + delta).coerceIn(0, ordered.lastIndex)
        if (target == index) return
        val moved = ordered.removeAt(index)
        ordered.add(target, moved)
        api.reorder(session, ordered.map { it.id })
        refresh(force = true)
    }

    suspend fun registerDeviceToken(
        session: StoredSession,
        deviceId: String,
        token: String,
        appVersion: String,
        deviceName: String,
    ) {
        api.registerDeviceToken(session, deviceId, token, appVersion, deviceName)
    }

    /** Guest registration needs no session; the device id scopes the token. */
    suspend fun registerGuestDeviceToken(
        deviceId: String,
        token: String,
        appVersion: String,
        deviceName: String,
    ) {
        api.registerGuestDeviceToken(deviceId, token, appVersion, deviceName)
    }

    /** Presence ping for every Android install, including signed-out guests. */
    suspend fun registerAndroidInstall(
        deviceId: String,
        deviceName: String,
        appVersion: String,
        signedIn: Boolean,
        accessToken: String?,
    ) {
        api.registerAndroidInstall(deviceId, deviceName, appVersion, signedIn, accessToken)
    }

    suspend fun recipients(session: StoredSession): List<PushRecipient> = api.recipients(session)

    suspend fun androidDevices(session: StoredSession): List<AndroidDevice> = api.androidDevices(session)

    suspend fun sendNotification(
        session: StoredSession,
        title: String,
        message: String,
        route: String,
        audience: String,
        targetUserIds: List<String>,
        targetDeviceIds: List<String>,
    ): DeliverySummary {
        val id = api.createNotification(
            session,
            title,
            message,
            route,
            audience,
            targetUserIds,
            targetDeviceIds,
        )
        return api.deliverNotification(session, id)
    }

    suspend fun notificationHistory(session: StoredSession): List<PushNotificationRecord> =
        api.notificationHistory(session)

    suspend fun clearNotificationHistory(session: StoredSession): Int =
        api.clearNotificationHistory(session)

    var lastError: String? = null
        private set

    private companion object {
        const val CACHE_TTL_MS = 30_000L
    }
}
