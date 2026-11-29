package com.revibe.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android session persistence. Tokens are encrypted with an AES-256-GCM key held
 * in the Android Keystore (hardware-backed where the device supports it); only
 * ciphertext is written to private SharedPreferences.
 */
class AndroidAuthSessionStore(context: Context) : AuthSessionStore {

    private val prefs = context.getSharedPreferences("revibe.account", Context.MODE_PRIVATE)

    override suspend fun load(): StoredSession? {
        val encoded = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = 12
            val iv = raw.copyOfRange(0, ivLength)
            val payload = raw.copyOfRange(ivLength, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            decode(cipher.doFinal(payload).decodeToString())
        }.getOrNull()
    }

    override suspend fun save(session: StoredSession) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(encode(session).encodeToByteArray())
        val combined = cipher.iv + encrypted
        prefs.edit().putString(KEY, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
    }

    override suspend fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(SESSION_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(SESSION_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encode(session: StoredSession): String = buildJsonObject {
        put("accessToken", session.accessToken)
        put("refreshToken", session.refreshToken)
        put("expiresAt", session.expiresAt)
        put("user", buildJsonObject {
            put("id", session.user.id)
            put("email", session.user.email)
            put("displayName", session.user.displayName)
            put("avatarUrl", session.user.avatarUrl)
        })
    }.toString()

    private fun decode(raw: String): StoredSession {
        val root = Json.parseToJsonElement(raw).jsonObject
        val user = root["user"]?.jsonObject ?: JsonObject(emptyMap())
        fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
        return StoredSession(
            accessToken = root.string("accessToken").orEmpty(),
            refreshToken = root.string("refreshToken").orEmpty(),
            expiresAt = root["expiresAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            user = AccountUser(
                id = user.string("id").orEmpty(),
                email = user.string("email").orEmpty(),
                displayName = user.string("displayName"),
                avatarUrl = user.string("avatarUrl"),
            ),
        )
    }

    internal companion object {
        const val SESSION_ALIAS = "revibe.account.session"
        private const val KEY = "session"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
