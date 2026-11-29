package com.revibe.account

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Keeps the PKCE verifier for an in-flight password recovery. It lives in
 * private SharedPreferences because Android can kill the process between the
 * email being sent and the user opening the link. On its own the verifier
 * cannot produce a session: the emailed single-use code is still required.
 */
class AndroidPasswordRecoveryStore(context: Context) : PasswordRecoveryStore {

    private val prefs = context.getSharedPreferences("revibe.account.recovery", Context.MODE_PRIVATE)

    override suspend fun load(): PendingRecovery? {
        val raw = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val root = Json.parseToJsonElement(raw).jsonObject
            PendingRecovery(
                email = root["email"]?.jsonPrimitive?.content.orEmpty(),
                codeVerifier = root["codeVerifier"]?.jsonPrimitive?.content.orEmpty(),
                createdAt = root["createdAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            ).takeIf { it.email.isNotBlank() && it.codeVerifier.isNotBlank() }
        }.getOrNull()
    }

    override suspend fun save(pending: PendingRecovery) {
        val encoded = buildJsonObject {
            put("email", pending.email)
            put("codeVerifier", pending.codeVerifier)
            put("createdAt", pending.createdAt)
        }.toString()
        prefs.edit().putString(KEY, encoded).apply()
    }

    override suspend fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private companion object {
        const val KEY = "pending"
    }
}
