package com.revibe.update

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * A notification action can start an activity reliably; a background broadcast
 * cannot always launch the package installer. This activity is invisible and
 * finishes as soon as the system installer (or the unknown-sources setting) opens.
 */
class UpdateInstallActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val apkPath = intent.getStringExtra(UPDATE_EXTRA_APK_PATH)
        val version = intent.getStringExtra(UPDATE_EXTRA_VERSION).orEmpty()
        if (apkPath.isNullOrBlank() || !isAllowedPath(apkPath)) {
            finish()
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            val result = AndroidUpdateInstaller(this@UpdateInstallActivity).launch(apkPath, version)
            if (!result.accepted) {
                Toast.makeText(
                    this@UpdateInstallActivity,
                    result.message ?: "The update could not be opened.",
                    Toast.LENGTH_LONG,
                ).show()
            }
            finish()
        }
    }

    private fun isAllowedPath(path: String): Boolean {
        val root = File(cacheDir, "updates").canonicalFile
        val apk = File(path).canonicalFile
        return apk.isFile && apk.path.startsWith(root.path + File.separator)
    }
}
