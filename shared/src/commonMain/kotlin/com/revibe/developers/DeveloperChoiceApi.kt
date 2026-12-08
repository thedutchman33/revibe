package com.revibe.developers

import com.revibe.account.CloudConfig
import com.revibe.account.StoredSession
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Backend transport for everything admin-related.
 *
 * Public reads use only the publishable anon key, so guests see Developer's
 * Choice. Every administrative write carries the signed-in session and is still
 * authorized again by RLS / SECURITY DEFINER functions on the server.
 */
class DeveloperChoiceApi(
    private val http: HttpClient,
    private val config: CloudConfig,
    private val clientInfo: String = "revibe-desktop",
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }

    private val publicPublicationSelect =
        "id,title,description,artwork_url,sort_order,published,published_at," +
            "dev_choice_tracks(entry_id,track_id,position,track)"

    private val adminPublicationSelect =
        "id,playlist_id,title,description,artwork_url,sort_order,published,published_at," +
            "dev_choice_tracks(entry_id,track_id,position,track)"

    /** Public, read-only: no authentication required and safe for guests. */
    suspend fun loadPublished(): List<DeveloperChoicePlaylist> = guarded {
        ensureConfigured()
        val response = http.get(config.restUrl("/dev_choice_playlists")) {
            publicHeaders()
            parameter("select", publicPublicationSelect)
            parameter("published", "eq.true")
            parameter("deleted_at", "is.null")
            parameter("order", "sort_order.asc,created_at.asc")
        }
        ensureSuccess(response)
        response.body()
    }

    /** Admin view: includes unpublished rows so library status stays accurate. */
    suspend fun loadAll(session: StoredSession): List<DeveloperChoicePlaylist> = guarded {
        ensureConfigured()
        val response = http.get(config.restUrl("/dev_choice_playlists")) {
            cloud(session)
            parameter("select", adminPublicationSelect)
            parameter("deleted_at", "is.null")
            parameter("order", "sort_order.asc,created_at.asc")
        }
        ensureSuccess(response)
        response.body()
    }

    suspend fun publish(
        session: StoredSession,
        playlistId: String,
        title: String,
        description: String,
        artworkUrl: String?,
    ): String = guarded {
        ensureConfigured()
        val response = http.post(config.restUrl("/rpc/admin_publish_playlist")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    PublishArgs.serializer(),
                    PublishArgs(
                        p_playlist_id = playlistId,
                        p_title = title.take(200),
                        p_description = description.take(2000),
                        p_artwork_url = artworkUrl?.trim()?.takeIf { it.isNotEmpty() },
                    ),
                ),
            )
        }
        ensureSuccess(response)
        response.bodyAsText().trim().trim('"')
    }

    suspend fun updatePublication(
        session: StoredSession,
        id: String,
        title: String,
        description: String,
        artworkUrl: String?,
        sortOrder: Int? = null,
    ): Unit = guarded {
        val response = http.post(config.restUrl("/rpc/admin_update_publication")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    UpdateArgs.serializer(),
                    UpdateArgs(
                        p_id = id,
                        p_title = title.take(200),
                        p_description = description.take(2000),
                        p_artwork_url = artworkUrl?.trim().orEmpty(),
                        p_sort_order = sortOrder,
                    ),
                ),
            )
        }
        ensureSuccess(response)
    }

    suspend fun setPublished(session: StoredSession, id: String, published: Boolean): Unit = guarded {
        val response = http.post(config.restUrl("/rpc/admin_set_publication_published")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    PublishStateArgs.serializer(),
                    PublishStateArgs(p_id = id, p_published = published),
                ),
            )
        }
        ensureSuccess(response)
    }

    suspend fun reorder(session: StoredSession, ids: List<String>): Unit = guarded {
        val response = http.post(config.restUrl("/rpc/admin_reorder_publications")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ReorderArgs.serializer(), ReorderArgs(p_ids = ids)))
        }
        ensureSuccess(response)
    }

    suspend fun deletePublication(session: StoredSession, id: String): Unit = guarded {
        val response = http.post(config.restUrl("/rpc/admin_delete_publication")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(PublicationIdArgs.serializer(), PublicationIdArgs(p_id = id)))
        }
        ensureSuccess(response)
    }

    suspend fun registerDeviceToken(
        session: StoredSession,
        deviceId: String,
        token: String,
        appVersion: String,
        deviceName: String,
    ): Unit = guarded {
        val response = http.post(config.restUrl("/rpc/register_android_device_token")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    DeviceTokenArgs.serializer(),
                    DeviceTokenArgs(
                        p_device_id = deviceId,
                        p_token = token,
                        p_app_version = appVersion,
                        p_device_name = deviceName,
                    ),
                ),
            )
        }
        ensureSuccess(response)
    }

    /** Records this install's app version even when nobody has signed in. */
    suspend fun registerAndroidInstall(
        deviceId: String,
        deviceName: String,
        appVersion: String,
        signedIn: Boolean,
        accessToken: String?,
    ): Unit = guarded {
        ensureConfigured()
        val response = http.post(config.restUrl("/rpc/register_android_app_install")) {
            publicHeaders()
            if (!accessToken.isNullOrBlank()) bearerAuth(accessToken)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    InstallArgs.serializer(),
                    InstallArgs(
                        p_device_id = deviceId,
                        p_device_name = deviceName,
                        p_app_version = appVersion,
                        p_signed_in = signedIn,
                    ),
                ),
            )
        }
        ensureSuccess(response)
    }

    suspend fun androidDevices(session: StoredSession): List<AndroidDevice> = guarded {
        val response = http.post(config.restUrl("/rpc/admin_list_android_devices")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        ensureSuccess(response)
        response.body()
    }

    /** Signed-in accounts and guest devices with a live FCM token. */
    suspend fun recipients(session: StoredSession): List<PushRecipient> = guarded {
        val response = http.post(config.restUrl("/rpc/admin_list_push_targets")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        ensureSuccess(response)
        response.body()
    }

    /** Registers an FCM token while signed out. The RPC is anonymous-safe. */
    suspend fun registerGuestDeviceToken(
        deviceId: String,
        token: String,
        appVersion: String,
        deviceName: String,
    ): Unit = guarded {
        ensureConfigured()
        val response = http.post(config.restUrl("/rpc/register_android_guest_device_token")) {
            publicHeaders()
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    GuestDeviceTokenArgs.serializer(),
                    GuestDeviceTokenArgs(
                        p_device_id = deviceId,
                        p_token = token,
                        p_app_version = appVersion,
                        p_device_name = deviceName,
                    ),
                ),
            )
        }
        ensureSuccess(response)
    }

    suspend fun createNotification(
        session: StoredSession,
        title: String,
        body: String,
        route: String?,
        audience: String,
        targetUserIds: List<String>,
        targetDeviceIds: List<String>,
    ): String = guarded {
        val response = http.post(config.restUrl("/rpc/admin_create_notification")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    NotificationArgs.serializer(),
                    NotificationArgs(
                        p_title = title.trim(),
                        p_body = body.trim(),
                        p_route = route?.trim()?.takeIf { it.isNotEmpty() },
                        p_audience = audience,
                        p_target_user_ids = targetUserIds,
                        p_target_device_ids = targetDeviceIds,
                    ),
                ),
            )
        }
        ensureSuccess(response)
        response.bodyAsText().trim().trim('"')
    }

    /** Calls the Edge Function that owns the FCM service account. */
    suspend fun deliverNotification(session: StoredSession, notificationId: String): DeliverySummary = guarded {
        ensureConfigured()
        val response = http.post("${config.baseUrl}/functions/v1/send-push") {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(DeliverArgs.serializer(), DeliverArgs(notification_id = notificationId)))
        }
        val text = runCatching { response.bodyAsText() }.getOrDefault("")
        if (!response.status.isSuccess()) {
            val message = runCatching {
                json.decodeFromString<FunctionError>(text).error
            }.getOrNull()
            throw DeveloperChoiceException(
                message ?: "Notification delivery failed (${response.status.value}).",
                response.status.value,
            )
        }
        runCatching { json.decodeFromString<DeliverySummary>(text) }.getOrDefault(DeliverySummary())
    }

    suspend fun notificationHistory(session: StoredSession, limit: Int = 30): List<PushNotificationRecord> = guarded {
        val response = http.get(config.restUrl("/push_notifications")) {
            cloud(session)
            parameter("select", "*")
            parameter("order", "created_at.desc")
            parameter("limit", limit.toString())
        }
        ensureSuccess(response)
        response.body()
    }

    /** Deletes every delivery-history record; deliveries cascade server-side. */
    suspend fun clearNotificationHistory(session: StoredSession): Int = guarded {
        val response = http.post(config.restUrl("/rpc/admin_clear_push_history")) {
            cloud(session)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        ensureSuccess(response)
        response.bodyAsText().trim().toIntOrNull() ?: 0
    }

    private fun ensureConfigured() {
        if (!config.isConfigured) {
            throw DeveloperChoiceException(config.validationError ?: "Cloud sign-in is not configured.", 0)
        }
    }

    private fun HttpRequestBuilder.publicHeaders() {
        header("apikey", config.anonKey)
        header("X-Client-Info", clientInfo)
    }

    private fun HttpRequestBuilder.cloud(session: StoredSession) {
        publicHeaders()
        bearerAuth(session.accessToken)
    }

    private suspend fun ensureSuccess(response: HttpResponse) {
        if (response.status.isSuccess()) return
        val text = runCatching { response.bodyAsText() }.getOrDefault("")
        val message = runCatching { json.decodeFromString<PostgrestError>(text).message }.getOrNull()
            ?: text.takeIf { it.isNotBlank() }?.take(240)
        throw DeveloperChoiceException(
            message ?: "The cloud rejected the request (${response.status.value}).",
            response.status.value,
        )
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: DeveloperChoiceException) {
        throw error
    } catch (error: Exception) {
        throw DeveloperChoiceException(
            "Could not reach the ReVibe backend. Check your connection and try again.",
            0,
            error,
        )
    }

    @Serializable private data class PublishArgs(
        val p_playlist_id: String,
        val p_title: String,
        val p_description: String,
        val p_artwork_url: String? = null,
    )

    @Serializable private data class UpdateArgs(
        val p_id: String,
        val p_title: String,
        val p_description: String,
        val p_artwork_url: String? = null,
        val p_sort_order: Int? = null,
    )

    @Serializable private data class PublishStateArgs(val p_id: String, val p_published: Boolean)

    @Serializable private data class ReorderArgs(val p_ids: List<String>)

    @Serializable private data class PublicationIdArgs(val p_id: String)

    @Serializable private data class DeviceTokenArgs(
        val p_device_id: String,
        val p_token: String,
        val p_app_version: String,
        val p_device_name: String = "",
    )

    @Serializable private data class GuestDeviceTokenArgs(
        val p_device_id: String,
        val p_token: String,
        val p_app_version: String,
        val p_device_name: String = "",
    )

    @Serializable private data class InstallArgs(
        val p_device_id: String,
        val p_device_name: String = "",
        val p_app_version: String = "",
        val p_signed_in: Boolean = false,
    )

    @Serializable private data class NotificationArgs(
        val p_title: String,
        val p_body: String,
        val p_route: String? = null,
        val p_audience: String = "all",
        val p_target_user_ids: List<String> = emptyList(),
        val p_target_device_ids: List<String> = emptyList(),
    )

    @Serializable private data class DeliverArgs(val notification_id: String)

    @Serializable private data class PostgrestError(
        val message: String? = null,
        val details: String? = null,
        val hint: String? = null,
        val code: String? = null,
    )

    @Serializable private data class FunctionError(@SerialName("error") val error: String? = null)
}
