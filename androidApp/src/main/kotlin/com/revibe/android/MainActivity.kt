package com.revibe.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import com.revibe.account.OAuthCallbackBus
import com.revibe.android.playback.RevibePlaybackService
import com.revibe.android.push.RevibePush
import com.revibe.android.ui.RevibeAndroidApp
import com.revibe.platform.AndroidDocumentPicker
import com.revibe.platform.PickedDocument

class MainActivity : ComponentActivity() {

    /** Guards against a deep link being handled twice in one process. */
    private var lastProcessedCode: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    /** True when the user left for the consent page and has not returned yet. */
    private var leftForBrowser = false

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            AndroidDocumentPicker.deliver(null)
            return@registerForActivityResult
        }
        val document = runCatching { readDocument(uri) }.getOrNull()
        AndroidDocumentPicker.deliver(document)
    }

    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        AndroidDocumentPicker.deliverTree(uri?.path ?: uri?.toString())
    }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // A guest becomes reachable only after Android can actually show the
        // notification, so registration is retried on a grant.
        if (granted) (application as RevibeApplication).registerPushToken()
    }

    private val mediaPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Local files stay empty until the user grants it. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AndroidDocumentPicker.openDocument = { mimeTypes -> openDocument.launch(mimeTypes) }
        AndroidDocumentPicker.openTree = { openTree.launch(null) }
        handleIntent(intent)

        val app = application as RevibeApplication
        handlePushRoute(intent, app)
        setContent {
            RevibeAndroidApp(app.viewModel)
        }
        // Let the first Home frame settle before interrupting it with two system
        // permission dialogs; the prompts are still shown on every first run.
        window.decorView.postDelayed({ requestRuntimePermissions() }, 2500)
    }

    override fun onStart() {
        super.onStart()
        // The system may stop the media session while Revibe sits paused in the
        // background. Restore it whenever the app returns, not only on cold start;
        // otherwise later playback runs without a foreground service and the OS
        // can freeze it when the screen turns off.
        startService(Intent(this, RevibePlaybackService::class.java))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        handlePushRoute(intent, application as RevibeApplication)
    }

    override fun onPause() {
        super.onPause()
        if (OAuthCallbackBus.isAwaiting()) leftForBrowser = true
    }

    override fun onResume() {
        super.onResume()
        val app = application as RevibeApplication
        // The user may have enabled notifications in system settings.
        app.registerPushToken()
        // A mandatory update gate unlocks only when the installed package really
        // satisfies the policy, including when the installer was cancelled.
        app.viewModel.onAppResumed(installedVersionCode())
        // Record the first destination once the Activity is actually foreground.
        app.viewModel.trackCurrentScreen()
        if (!leftForBrowser) return
        leftForBrowser = false
        // The deep link arrives just before this resume; give it a moment so a
        // real callback wins, then treat an empty return as a cancelled flow.
        mainHandler.postDelayed({
            if (OAuthCallbackBus.isAwaiting()) OAuthCallbackBus.cancel()
        }, 900)
    }

    private fun handleIntent(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (data.scheme != "revibe" || data.host != "auth-callback") return
        val code = data.getQueryParameter("code")
        // The same link can be replayed by the launcher or a duplicate intent.
        if (code != null && code == lastProcessedCode) return
        lastProcessedCode = code
        if (data.getQueryParameter("flow") == "recovery") {
            val app = application as RevibeApplication
            if (code.isNullOrBlank()) {
                val description = data.getQueryParameter("error_description")
                app.viewModel.showAccountError(
                    description?.take(180) ?: "That reset link is no longer valid. Request a new one.",
                )
            } else {
                app.viewModel.completePasswordReset(code)
            }
            return
        }
        OAuthCallbackBus.deliver(data)
    }

    private fun installedVersionCode(): Int = runCatching {
        PackageInfoCompat.getLongVersionCode(
            packageManager.getPackageInfo(packageName, 0),
        ).toInt()
    }.getOrDefault(0)

    /** A notification tap carries the screen the administrator chose. */
    private fun handlePushRoute(intent: Intent?, app: RevibeApplication) {
        val route = intent?.getStringExtra(RevibePush.EXTRA_ROUTE) ?: return
        intent.removeExtra(RevibePush.EXTRA_ROUTE)
        if (route.isBlank()) {
            app.viewModel.openHome()
        } else {
            app.viewModel.openNotificationDestination(route)
        }
    }

    private fun requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                mediaPermission.launch(Manifest.permission.READ_MEDIA_AUDIO)
            }
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            mediaPermission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun readDocument(uri: Uri): PickedDocument? {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            ?: uri.lastPathSegment
            ?: "import"
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return PickedDocument(name, bytes)
    }

    override fun onDestroy() {
        AndroidDocumentPicker.openDocument = null
        AndroidDocumentPicker.openTree = null
        super.onDestroy()
    }
}
