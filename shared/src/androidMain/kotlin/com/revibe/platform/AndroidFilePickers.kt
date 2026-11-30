package com.revibe.platform

import android.net.Uri
import com.revibe.FolderPicker

class AndroidFolderPicker : FolderPicker {
    override suspend fun pickFolder(): String? = AndroidDocumentPicker.pickTree()
        ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
}
