/*
 * Token harvest ported from BitChord v1.9.2 (GPL-3.0), SpotifyToken.kt.
 * Revibe is GPL-3.0; see docs/LICENSE_AND_COMPLIANCE.md.
 */
package com.revibe.android.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.revibe.spotify.SpotifyBrowserSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.coroutines.resume

/**
 * Loads the real Spotify web player with the signed-in `sp_dc` cookie and
 * reads the access token the page mints for itself. Spotify rejects a token
 * Revibe signs directly with `/api/token`, so the browser page has to mint it.
 */
object SpotifyTokenHarvester {
    private const val OPEN_URL = "https://open.spotify.com/"
    private const val BRIDGE = "RevibeSpotifyTokenBridge"
    private const val TIMEOUT_MS = 20_000L
    private const val DEFAULT_TOKEN_LIFETIME_MS = 3_600_000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Safari/537.36"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun harvest(
        context: Context,
        spDc: String,
    ): SpotifyBrowserSession? {
        if (spDc.isBlank()) return null
        return withContext(Dispatchers.Main) {
            harvestOnMain(context, spDc)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun harvestOnMain(
        context: Context,
        spDc: String,
    ): SpotifyBrowserSession? {
        val deferred = CompletableDeferred<SpotifyBrowserSession?>()
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        for (url in listOf(OPEN_URL, "https://accounts.spotify.com/")) {
            cookies.setCookie(url, "sp_dc=$spDc; Domain=.spotify.com; Path=/; Secure")
        }
        cookies.flush()
        // The player caches its token and would skip /api/token, leaving the hook
        // with nothing to see. Only the Spotify WebView exists in Revibe.
        runCatching { WebStorage.getInstance().deleteAllData() }

        var webView: WebView? = null
        return try {
            webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = USER_AGENT
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webChromeClient = WebChromeClient()
                addJavascriptInterface(TokenBridge(deferred, spDc), BRIDGE)
                webViewClient =
                    object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            view?.evaluateJavascript(HOOK_SCRIPT, null)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.evaluateJavascript(HOOK_SCRIPT, null)
                        }
                    }
                loadUrl(OPEN_URL)
            }

            val session = withTimeoutOrNull(TIMEOUT_MS) { deferred.await() } ?: return null
            val clientVersion =
                withTimeoutOrNull(2_000L) { evaluate(webView, CLIENT_VERSION_SCRIPT) }.orEmpty()
            val deviceId =
                cookieValue(CookieManager.getInstance().getCookie(OPEN_URL), "sp_t")
                    .orEmpty()
            session.copy(
                spT = deviceId.ifBlank { session.spT },
                clientVersion = clientVersion,
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching {
                webView?.removeJavascriptInterface(BRIDGE)
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    private suspend fun evaluate(webView: WebView, script: String): String? =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                val decoded =
                    runCatching {
                        json.parseToJsonElement(value).jsonPrimitive.contentOrNull
                    }.getOrNull()
                continuation.resume(decoded)
            }
        }

    private fun cookieValue(cookieHeader: String?, name: String): String? =
        cookieHeader
            ?.split(';')
            ?.firstNotNullOfOrNull { part ->
                val separator = part.indexOf('=')
                if (separator <= 0 || part.substring(0, separator).trim() != name) {
                    null
                } else {
                    part.substring(separator + 1).trim().takeIf(String::isNotEmpty)
                }
            }

    // Public so WebView's reflection can invoke the @JavascriptInterface method.
    class TokenBridge(
        private val deferred: CompletableDeferred<SpotifyBrowserSession?>,
        private val spDc: String,
    ) {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        @JavascriptInterface
        fun onTokenPayload(payload: String?) {
            if (payload.isNullOrBlank() || deferred.isCompleted) return
            runCatching {
                val root = json.parseToJsonElement(payload).jsonObject
                val anonymous = root["isAnonymous"]?.jsonPrimitive?.booleanOrNull ?: false
                val token = root["accessToken"]?.jsonPrimitive?.contentOrNull
                if (anonymous || token.isNullOrBlank()) return
                val expiresAt =
                    root["accessTokenExpirationTimestampMs"]?.jsonPrimitive?.longOrNull
                        ?.takeIf { it > System.currentTimeMillis() }
                        ?: (System.currentTimeMillis() + DEFAULT_TOKEN_LIFETIME_MS)
                val clientId = root["clientId"]?.jsonPrimitive?.contentOrNull
                deferred.complete(
                    SpotifyBrowserSession(
                        spDc = spDc,
                        accessToken = token,
                        accessTokenExpiresAtMs = expiresAt,
                        clientId = clientId,
                    ),
                )
            }
        }
    }

    private val HOOK_SCRIPT = """
        (function () {
          if (window.__revibeTokenHook) return;
          window.__revibeTokenHook = true;
          var report = function (body) {
            try { $BRIDGE.onTokenPayload(body); } catch (e) {}
          };
          var isToken = function (u) {
            try { return String(u).indexOf('/api/token') !== -1; } catch (e) { return false; }
          };
          var origFetch = window.fetch;
          if (origFetch) {
            window.fetch = function (input, init) {
              var url = (input && input.url) ? input.url : input;
              var result = origFetch.apply(this, arguments);
              if (isToken(url)) {
                try {
                  result.then(function (res) {
                    res.clone().text().then(report).catch(function () {});
                  }).catch(function () {});
                } catch (e) {}
              }
              return result;
            };
          }
          var origOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function (method, url) {
            this.__revibeUrl = url;
            return origOpen.apply(this, arguments);
          };
          var origSend = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.send = function () {
            var xhr = this;
            try {
              xhr.addEventListener('load', function () {
                if (isToken(xhr.__revibeUrl)) {
                  try { report(xhr.responseText); } catch (e) {}
                }
              });
            } catch (e) {}
            return origSend.apply(this, arguments);
          };
        })();
    """.trimIndent()

    private val CLIENT_VERSION_SCRIPT = """
        (function () {
          try {
            var element = document.getElementById('appServerConfig');
            if (!element) return '';
            var config = JSON.parse(atob(element.textContent.trim()));
            return config.clientVersion || '';
          } catch (e) {
            return '';
          }
        })()
    """.trimIndent()
}
