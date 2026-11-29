package com.revibe.account

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Delivers the OAuth callback deep link from the Activity to whichever launcher
 * is awaiting it. Only one sign-in can be in flight at a time.
 */
object OAuthCallbackBus {
    private val mutex = Mutex()
    private var pending: CompletableDeferred<Uri>? = null

    suspend fun await(timeoutMillis: Long): Uri? = mutex.withLock {
        val deferred = CompletableDeferred<Uri>()
        pending = deferred
        withTimeoutOrNull(timeoutMillis) { deferred.await() }
    }

    fun deliver(uri: Uri) {
        pending?.complete(uri)
        pending = null
    }

    fun cancel() {
        pending?.completeExceptionally(OAuthException("Google sign-in was cancelled.", cancelled = true))
        pending = null
    }

    fun isAwaiting(): Boolean = pending != null
}

/**
 * Supabase PKCE sign-in for Android. The consent page opens in the system
 * browser and returns through the `revibe://auth-callback` deep link; Revibe
 * never sees a Google password. The redirect URI must be allow-listed in
 * Supabase Authentication → URL Configuration.
 */
class AndroidOAuthLauncher(
    private val context: Context,
    private val config: CloudConfig,
    private val redirectUri: String = DEFAULT_REDIRECT,
    private val timeoutMillis: Long = 180_000,
) : OAuthLauncher {

    override val isConfigured: Boolean get() = config.isConfigured

    override suspend fun authorize(provider: String): OAuthAuthorization {
        if (!config.isConfigured) {
            throw OAuthException(config.validationError ?: "Cloud sign-in is not configured.")
        }
        val state = randomToken(24)
        val verifier = randomToken(48)
        val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()))
        val callback = "$redirectUri?state=${encode(state)}"
        val authorizeUrl = buildString {
            append(config.authUrl("/authorize"))
            append("?provider=").append(encode(provider))
            append("&redirect_to=").append(encode(callback))
            append("&code_challenge=").append(encode(challenge))
            append("&code_challenge_method=S256")
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authorizeUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            throw OAuthException("No web browser is available for Google sign-in.")
        }

        val result = OAuthCallbackBus.await(timeoutMillis)
            ?: throw OAuthException("Google sign-in timed out. Try again.", cancelled = true)
        val parameters = result.queryParameters()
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

    private fun Uri.queryParameters(): Map<String, String> =
        query?.split('&')?.mapNotNull { part ->
            val key = part.substringBefore('=', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Uri.decode(key) to Uri.decode(part.substringAfter('=', ""))
        }?.toMap().orEmpty()

    private fun randomToken(bytes: Int): String {
        val buffer = ByteArray(bytes)
        SecureRandom().nextBytes(buffer)
        return base64Url(buffer)
    }

    private fun base64Url(value: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value)

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    companion object {
        const val DEFAULT_REDIRECT = "revibe://auth-callback"
    }
}
