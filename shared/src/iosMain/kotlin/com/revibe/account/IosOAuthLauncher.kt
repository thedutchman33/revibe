@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.revibe.account

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/**
 * Receives the `revibe://auth-callback` URL from SwiftUI's `onOpenURL` and hands
 * it to the sign-in that is waiting for it. Only one sign-in can be in flight.
 */
object IosOAuthBridge {
    @Volatile
    private var pending: CompletableDeferred<String>? = null

    suspend fun await(timeoutMillis: Long): String? {
        val deferred = CompletableDeferred<String>()
        pending = deferred
        return try {
            withTimeoutOrNull(timeoutMillis) { deferred.await() }
        } finally {
            if (pending === deferred) pending = null
        }
    }

    /** Called by the Swift host with the full callback URL. */
    fun deliver(url: String) {
        pending?.complete(url)
        pending = null
    }

    fun cancel() {
        pending?.completeExceptionally(OAuthException("Google sign-in was cancelled.", cancelled = true))
        pending = null
    }
}

/**
 * Supabase PKCE sign-in for iOS. The consent page opens in Safari and returns
 * through the `revibe://auth-callback` URL scheme declared in Info.plist. Revibe
 * never sees a provider password and the verifier stays in this process.
 */
class IosOAuthLauncher(
    private val config: CloudConfig,
    private val redirectUri: String = DEFAULT_REDIRECT,
    private val timeoutMillis: Long = 180_000,
) : OAuthLauncher {

    override val isConfigured: Boolean get() = config.isConfigured

    override suspend fun authorize(provider: String): OAuthAuthorization {
        if (!config.isConfigured) {
            throw OAuthException(config.validationError ?: "Cloud sign-in is not configured.")
        }
        val state = randomUrlSafeToken(24)
        val verifier = randomUrlSafeToken(48)
        val challenge = pkceChallengeS256(verifier)
        val callback = "$redirectUri?state=${encode(state)}"
        val authorizeUrl = buildString {
            append(config.authUrl("/authorize"))
            append("?provider=").append(encode(provider))
            append("&redirect_to=").append(encode(callback))
            append("&code_challenge=").append(encode(challenge))
            append("&code_challenge_method=S256")
        }
        val url = NSURL.URLWithString(authorizeUrl)
            ?: throw OAuthException("Could not build the sign-in URL.")
        UIApplication.sharedApplication.openURL(
            url,
            options = emptyMap<Any?, Any>(),
            completionHandler = null,
        )

        val result = IosOAuthBridge.await(timeoutMillis)
            ?: throw OAuthException("Google sign-in timed out. Try again.", cancelled = true)
        val parameters = queryParameters(result)
        val error = parameters["error"]
        val description = parameters["error_description"]
        if (!error.isNullOrBlank() || !description.isNullOrBlank()) {
            throw OAuthException(
                when {
                    error == "access_denied" -> "Google sign-in was cancelled."
                    !description.isNullOrBlank() -> "Google sign-in failed: ${description.take(180)}"
                    else -> "Google sign-in failed. Try again."
                },
                cancelled = error == "access_denied",
            )
        }
        if (parameters["state"] != state) {
            throw OAuthException("Google sign-in returned an unexpected state. Try again.")
        }
        val code = parameters["code"]?.takeIf { it.isNotBlank() }
            ?: throw OAuthException("Google sign-in did not return an authorization code. Try again.")
        return OAuthAuthorization(code = code, codeVerifier = verifier)
    }

    private fun queryParameters(url: String): Map<String, String> {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { part ->
            val key = part.substringBefore('=', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            decode(key) to decode(part.substringAfter('=', ""))
        }.toMap()
    }

    private fun encode(value: String): String = buildString {
        value.encodeToByteArray().forEach { byte ->
            val code = byte.toInt() and 0xff
            val safe = code in 'a'.code..'z'.code ||
                code in 'A'.code..'Z'.code ||
                code in '0'.code..'9'.code ||
                code == '-'.code || code == '_'.code || code == '.'.code || code == '~'.code
            if (safe) {
                append(code.toChar())
            } else {
                append('%').append(HEX[code shr 4]).append(HEX[code and 0x0f])
            }
        }
    }

    private fun decode(value: String): String {
        val bytes = mutableListOf<Byte>()
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '%' && index + 2 < value.length) {
                val hex = value.substring(index + 1, index + 3).toIntOrNull(16)
                if (hex != null) {
                    bytes += hex.toByte()
                    index += 3
                    continue
                }
            }
            if (char == '+') {
                bytes += ' '.code.toByte()
            } else {
                bytes += char.toString().encodeToByteArray().firstOrNull() ?: 0
            }
            index++
        }
        return bytes.toByteArray().decodeToString()
    }

    private companion object {
        const val DEFAULT_REDIRECT = "revibe://auth-callback"
        const val HEX = "0123456789ABCDEF"
    }
}
