package com.revibe.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

/**
 * macOS session storage backed by the login Keychain. The item contains the
 * same JSON as the Windows DPAPI store, but never touches an application file.
 * `security` is part of macOS; failures are treated as a signed-out session.
 */
class MacKeychainAuthSessionStore(
    private val service: String = "com.revibe.account.session",
    private val account: String = "default",
) : AuthSessionStore {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun load(): StoredSession? = withContext(Dispatchers.IO) {
        val result = runSecurity(
            listOf("find-generic-password", "-s", service, "-a", account, "-w"),
            allowFailure = true,
        ) ?: return@withContext null
        runCatching {
            json.decodeFromString<StoredSession>(result.decodeToString())
        }.getOrNull()
    }

    override suspend fun save(session: StoredSession) = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(StoredSession.serializer(), session)
        val command = listOf(
            "add-generic-password",
            "-U",
            "-s", service,
            "-a", account,
            "-w", payload,
        )
        check(runSecurity(command, allowFailure = false) != null) {
            "Could not save the account session to the macOS Keychain."
        }
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        runSecurity(
            listOf("delete-generic-password", "-s", service, "-a", account),
            allowFailure = true,
        )
        Unit
    }

    private fun runSecurity(arguments: List<String>, allowFailure: Boolean): ByteArray? {
        val process = runCatching {
            ProcessBuilder(listOf("/usr/bin/security") + arguments)
                .redirectErrorStream(false)
                .start()
        }.getOrNull() ?: return null
        val completed = process.waitFor(10, TimeUnit.SECONDS)
        if (!completed) {
            process.destroyForcibly()
            return null
        }
        if (process.exitValue() != 0) {
            // A missing item is the normal signed-out state; never surface the
            // command's stderr because it can include the account name.
            if (!allowFailure) return null
            return null
        }
        return process.inputStream.use { it.readBytes() }.trimTrailingNewline()
    }

    private fun ByteArray.trimTrailingNewline(): ByteArray =
        if (isNotEmpty() && last() == '\n'.code.toByte()) copyOf(size - 1) else this
}
