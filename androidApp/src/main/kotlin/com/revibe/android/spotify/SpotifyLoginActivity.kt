package com.revibe.android.spotify

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.revibe.spotify.SpotifyBrowserSession
import com.revibe.spotify.spotifySessionCookie
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Plain-activity host for Spotify's login page. Compose's AndroidView interop
 * leaves the WebView surface black on some OEM devices, so the login page is
 * hosted directly and returns the harvested session as an activity result.
 */
class SpotifyLoginActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var webView: WebView
    private lateinit var status: LinearLayout
    private lateinit var statusText: TextView
    private var submitted = false

    private val cookiePoll =
        object : Runnable {
            override fun run() {
                if (submitted) return
                val cookie = spotifySessionCookie(CookieManager.getInstance().getCookie(OPEN_URL))
                if (cookie.isNullOrBlank()) {
                    handler.postDelayed(this, 1_000)
                } else {
                    harvest(cookie)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(0xFF121212.toInt()))

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF121212.toInt()) }
        webView =
            WebView(this).apply {
                setBackgroundColor(0xFF121212.toInt())
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    settings.forceDark = WebSettings.FORCE_DARK_OFF
                }
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient =
                    object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            status.visibility = LinearLayout.GONE
                        }
                    }
            }
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        status =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(48, 48, 48, 48)
                addView(ProgressBar(this@SpotifyLoginActivity))
                statusText =
                    TextView(this@SpotifyLoginActivity).apply {
                        text = "Loading Spotify…"
                        setTextColor(Color.WHITE)
                        textSize = 16f
                        setPadding(0, 24, 0, 0)
                    }
                addView(statusText)
            }
        root.addView(
            status,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER,
            ),
        )

        setContentView(root)
        webView.loadUrl(LOGIN_URL)
        handler.post(cookiePoll)
    }

    private fun harvest(cookie: String) {
        submitted = true
        status.visibility = LinearLayout.VISIBLE
        statusText.text = "Connecting to Spotify…"
        scope.launch {
            val session = SpotifyTokenHarvester.harvest(this@SpotifyLoginActivity, cookie)
            if (session == null) {
                statusText.text = "Spotify signed in, but its web player did not return a session."
                submitted = false
                handler.postDelayed(cookiePoll, 1_000)
                return@launch
            }
            CookieManager.getInstance().setCookie(
                OPEN_URL,
                "sp_dc=; Max-Age=0; Path=/; Domain=.spotify.com; Secure",
            )
            CookieManager.getInstance().flush()
            setResult(RESULT_OK, sessionIntent(session))
            finish()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(cookiePoll)
        scope.cancel()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    companion object {
        private const val OPEN_URL = "https://open.spotify.com/"
        private const val LOGIN_URL =
            "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

        private const val EXTRA_SP_DC = "sp_dc"
        private const val EXTRA_SP_T = "sp_t"
        private const val EXTRA_ACCESS_TOKEN = "access_token"
        private const val EXTRA_EXPIRES_AT = "expires_at"
        private const val EXTRA_CLIENT_ID = "client_id"
        private const val EXTRA_CLIENT_VERSION = "client_version"

        fun sessionFrom(intent: Intent?): SpotifyBrowserSession? {
            if (intent == null) return null
            val spDc = intent.getStringExtra(EXTRA_SP_DC).orEmpty()
            val accessToken = intent.getStringExtra(EXTRA_ACCESS_TOKEN).orEmpty()
            if (spDc.isBlank() || accessToken.isBlank()) return null
            return SpotifyBrowserSession(
                spDc = spDc,
                spT = intent.getStringExtra(EXTRA_SP_T).orEmpty(),
                accessToken = accessToken,
                accessTokenExpiresAtMs =
                    intent.getLongExtra(EXTRA_EXPIRES_AT, 0L).takeIf { it > 0L },
                clientId = intent.getStringExtra(EXTRA_CLIENT_ID),
                clientVersion = intent.getStringExtra(EXTRA_CLIENT_VERSION).orEmpty(),
            )
        }

        private fun sessionIntent(session: SpotifyBrowserSession): Intent =
            Intent().apply {
                putExtra(EXTRA_SP_DC, session.spDc)
                putExtra(EXTRA_SP_T, session.spT)
                putExtra(EXTRA_ACCESS_TOKEN, session.accessToken)
                session.accessTokenExpiresAtMs?.let { putExtra(EXTRA_EXPIRES_AT, it) }
                putExtra(EXTRA_CLIENT_ID, session.clientId)
                putExtra(EXTRA_CLIENT_VERSION, session.clientVersion)
            }
    }
}
