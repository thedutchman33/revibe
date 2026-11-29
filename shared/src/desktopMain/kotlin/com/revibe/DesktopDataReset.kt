package com.revibe

import com.revibe.data.JdbcLibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Desktop reset. Only ReVibe's own files inside the data directory are removed;
 * `REVIBE_HOME` can point somewhere shared, so unrelated files are never
 * cleared and no cloud endpoint is called.
 */
class DesktopDataReset(
    private val dataDirectory: File,
    private val store: JdbcLibraryStore,
) : AppDataReset {

    override suspend fun clearLocalData() = withContext(Dispatchers.IO) {
        store.close()
        val targets = OWNED_FILES.map { File(dataDirectory, it) }
        val failed = targets.filter { it.exists() && !it.deleteRecursively() }
        if (failed.isNotEmpty()) {
            throw IOException(
                "Could not delete ${failed.joinToString { it.name }}. Close ReVibe and try again.",
            )
        }
        dataDirectory.mkdirs()
        Unit
    }

    override fun relaunch(): Boolean {
        val command = commandLine() ?: return false
        val started = runCatching { ProcessBuilder(command).start() }.isSuccess
        if (!started) return false
        // The fresh process reopens SQLite and recreates the schema. Give the
        // launcher a moment to start before this process releases its files.
        runCatching { Thread.sleep(250) }
        exitProcess(0)
    }

    /**
     * jpackage sets `jpackage.app-path` for the packaged launcher. During a
     * Gradle run, the current Java command line is replayable because the app
     * was started with absolute paths.
     */
    private fun commandLine(): List<String>? {
        val packaged = System.getProperty("jpackage.app-path")
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.isFile }
        if (packaged != null) return listOf(packaged.absolutePath)

        val info = ProcessHandle.current().info()
        val command = info.command().orElse(null) ?: return null
        val executable = File(command)
        if (!executable.isFile) return null
        val javaLauncher = executable.name.equals("java.exe", true) ||
            executable.name.equals("javaw.exe", true) ||
            executable.name == "java"
        if (!javaLauncher) {
            return executable.absolutePath.takeIf { it.endsWith(".exe", ignoreCase = true) }?.let(::listOf)
        }
        val arguments = info.arguments().orElse(null) ?: return null
        if (arguments.isEmpty()) return null
        return listOf(command) + arguments.toList()
    }

    private companion object {
        /**
         * Everything DesktopGraph writes under the data directory: SQLite (+ WAL
         * and journal sidecars), the DPAPI session, artwork cache and updates.
         */
        val OWNED_FILES = listOf(
            "revibe.db",
            "revibe.db-wal",
            "revibe.db-shm",
            "revibe.db-journal",
            "account.session",
            "account.session.tmp",
            "cache",
            "updates",
        )
    }
}
