package com.revibe.platform

import android.net.Uri
import com.revibe.FolderPicker
import com.revibe.imports.ImportFilePicker
import com.revibe.imports.PickedTextFile
import com.revibe.imports.SpotifyArchiveEntries
import com.revibe.imports.archiveFingerprint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

class AndroidFolderPicker : FolderPicker {
    override suspend fun pickFolder(): String? = AndroidDocumentPicker.pickTree()
        ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
}

/**
 * Storage Access Framework picker. Files are read through the returned content
 * URI; nothing outside the chosen document is touched and no storage permission
 * is required.
 */
class AndroidImportFilePicker : ImportFilePicker {

    override suspend fun pickPlaylistFile(): PickedTextFile? {
        val document = AndroidDocumentPicker.pickDocument(
            arrayOf("text/*", "application/xml", "application/vnd.apple.mpegurl", "audio/x-mpegurl"),
        ) ?: return null
        if (document.bytes.size > MAX_PLAYLIST_BYTES) error("Playlist files must be smaller than 10 MB.")
        return PickedTextFile(document.name, decode(document.bytes))
    }

    override suspend fun pickSpotifyArchive(): SpotifyArchiveEntries? {
        val document = AndroidDocumentPicker.pickDocument(arrayOf("application/zip", "application/octet-stream"))
            ?: return null
        if (!document.name.endsWith(".zip", ignoreCase = true)) error("Choose the ZIP downloaded from Spotify.")
        if (document.bytes.size > MAX_ARCHIVE_BYTES) error("The Spotify ZIP is larger than the 200 MB import limit.")
        return withContext(Dispatchers.IO) { readArchive(document.bytes) }
    }

    private fun readArchive(bytes: ByteArray): SpotifyArchiveEntries {
        val files = mutableListOf<PickedTextFile>()
        var total = 0L
        var count = 0
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++count > MAX_ENTRIES) error("The archive contains too many files (limit $MAX_ENTRIES).")
                val name = entry.name.replace('\\', '/')
                validate(name)
                if (entry.isDirectory || !isRelevant(name)) continue
                val content = readLimited(zip, MAX_ENTRY_BYTES)
                total += content.size
                if (total > MAX_TOTAL_BYTES) error("The archive expands beyond the 128 MB processing limit.")
                files += PickedTextFile(name, decode(content))
            }
        }
        if (files.isEmpty()) error("No supported Spotify music files were found in this ZIP.")
        return SpotifyArchiveEntries(files, archiveFingerprint(files))
    }

    private fun validate(name: String) {
        val parts = name.split('/')
        require(!name.startsWith("/") && !Regex("^[A-Za-z]:").containsMatchIn(name) && ".." !in parts) {
            "The ZIP contains an unsafe path and was rejected."
        }
    }

    private fun isRelevant(name: String): Boolean {
        val lower = name.lowercase()
        val base = lower.substringAfterLast('/')
        return (base.endsWith(".json") && listOf(
            "playlist", "yourlibrary", "liked", "follow", "streaminghistory",
            "streaming_history", "searchqueries", "search_queries", "taste", "wrapped",
        ).any(base::contains)) ||
            ((base.endsWith(".md") || base.endsWith(".txt")) && base.contains("read"))
    }

    private fun readLimited(input: java.io.InputStream, limit: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) error("A file inside the ZIP exceeded the 64 MB limit.")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return bytes.copyOfRange(3, bytes.size).toString(Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return bytes.copyOfRange(2, bytes.size).toString(Charsets.UTF_16BE)
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            bytes.toString(Charset.forName("windows-1252"))
        }
    }

    private companion object {
        const val MAX_PLAYLIST_BYTES = 10L * 1024 * 1024
        const val MAX_ARCHIVE_BYTES = 200L * 1024 * 1024
        const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
        const val MAX_ENTRIES = 5_000
    }
}
