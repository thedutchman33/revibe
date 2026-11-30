/*
 * Ported from Metrolist (GPL-3.0), commit 647341a (meow.nyx.spotlib / spotifyimport).
 * Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.spotify

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.random.Random

private const val TOKEN_URL = "https://open.spotify.com/api/token"
private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
private const val OPEN_HOST = "https://open.spotify.com"

@Serializable
internal data class SpotifyTokenResponse(
    val accessToken: String? = null,
    val accessTokenExpirationTimestampMs: Long? = null,
    val isAnonymous: Boolean = true,
)

@Serializable
internal data class SpotifyClientTokenResponse(
    val response_type: String? = null,
    val granted_token: SpotifyGrantedToken? = null,
)

@Serializable
internal data class SpotifyGrantedToken(
    val token: String? = null,
    val expires_after_seconds: Long? = null,
)

internal class SpotifyAuth(
    private val http: HttpClient,
    private val config: SpotifyConfig,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Spotify may rotate sp_dc on the token response; the client persists this when present. */
    var refreshedSessionCookie: String? = null
        private set

    /** Device cookie returned with the token; the client-token request must reuse it. */
    var refreshedDeviceId: String? = null
        private set

    suspend fun fetchAccessToken(spDc: String): SpotifyTokenResponse {
        refreshedSessionCookie = null
        refreshedDeviceId = null
        val code = SpotifyTotp.code()
        val url =
            "$TOKEN_URL?reason=init&productType=web-player&totp=$code&totpServer=$code&totpVer=${SpotifyTotp.version()}"
        val response =
            http.get(url) {
                headers {
                    append(HttpHeaders.Accept, "*/*")
                    append(HttpHeaders.Referrer, "https://open.spotify.com/")
                    append(HttpHeaders.Cookie, "sp_dc=$spDc")
                }
            }
        if (response.status.value >= 400) {
            val message = "/api/token failed: HTTP ${response.status.value}"
            if (response.status.value == 401 || response.status.value == 403) {
                throw SpotifySessionExpiredException(message)
            }
            throw SpotifyAuthException(message)
        }
        val setCookies = response.headers.getAll(HttpHeaders.SetCookie)
        refreshedSessionCookie = spotifySetCookie(setCookies, "sp_dc")
        refreshedDeviceId = spotifySetCookie(setCookies, "sp_t")
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        val notes = body["_notes"]?.jsonPrimitive?.contentOrNull
        if (notes != null && notes.contains("not permitted", ignoreCase = true)) {
            throw SpotifyAuthException(
                "Spotify blocked this web-player session: $notes",
            )
        }
        val token = json.decodeFromJsonElement(SpotifyTokenResponse.serializer(), body)
        if (token.isAnonymous && !config.allowAnonymous) {
            throw SpotifySessionExpiredException(
                "Spotify reports the session is anonymous. Sign in to Spotify and try again.",
            )
        }
        if (token.accessToken == null) throw SpotifyAuthException("/api/token returned no access token")
        return token
    }

    suspend fun fetchClientToken(
        deviceId: String? = null,
        clientVersion: String? = null,
        clientId: String? = null,
    ): String {
        val payload =
            buildJsonObject {
                put(
                    "client_data",
                    buildJsonObject {
                        put(
                            "client_version",
                            clientVersion?.takeIf(String::isNotBlank) ?: config.appVersion,
                        )
                        put("client_id", clientId?.takeIf(String::isNotBlank) ?: config.webClientId)
                        put(
                            "js_sdk_data",
                            buildJsonObject {
                                put("device_brand", "unknown")
                                put("device_model", "unknown")
                                put("os", "android")
                                put("os_version", "unknown")
                                put("device_id", deviceId?.takeIf(String::isNotBlank) ?: randomDeviceId())
                                put("device_type", "smartphone")
                            },
                        )
                    },
                )
            }
        val response =
            http.post(CLIENT_TOKEN_URL) {
                headers {
                    append(HttpHeaders.Accept, "application/json")
                    append(HttpHeaders.UserAgent, config.userAgent)
                }
                setBody(
                    TextContent(
                        json.encodeToString(JsonObject.serializer(), payload),
                        ContentType.Application.Json,
                    ),
                )
            }
        if (response.status.value >= 400) {
            throw SpotifyAuthException("clienttoken failed: HTTP ${response.status.value}")
        }
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        val token =
            json.decodeFromJsonElement(SpotifyClientTokenResponse.serializer(), body).granted_token?.token
                ?: throw SpotifyAuthException("clienttoken returned no token")
        return token
    }

    private fun randomDeviceId(): String =
        (1..32).map { "0123456789abcdef"[Random.nextInt(16)] }.joinToString("")
}
