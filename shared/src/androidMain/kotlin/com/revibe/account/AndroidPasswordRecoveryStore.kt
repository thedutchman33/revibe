package com.revibe.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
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
 * Keeps the PKCE verifier for an in-flight password recovery. It lives in
 * private SharedPreferences because Android can kill the process between the
 * email being sent and the user opening the link. On its own the verifier
 * cannot produce a session: the emailed single-use code is still required.
 *
 * The payload is encrypted with an AES-256-GCM key in the Android Keystore, so
 * even a reader of the app's private data sees only ciphertext. A plaintext
 * value written by an older build is read once and immediately re-encrypted.
 */
class AndroidPasswordRecoveryStore(context: Context) : PasswordRecoveryStore {

    private val prefs = context.getSharedPreferences("revibe.account.recovery", Context.MODE_PRIVATE)

    override suspend fun load(): PendingRecovery? {
        val stored = prefs.getString(KEY, null)?.takeIf { it.isNotBlank() } ?: return null
        decrypt(stored)?.let { return it }
        // One-time migration from the previous plaintext JSON format.
        return runCatching { decode(stored) }.getOrNull()?.also { save(it) }
    }

    override suspend fun save(pending: PendingRecovery) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(encode(pending).encodeToByteArray())
        val combined = cipher.iv + encrypted
        prefs.edit().putString(KEY, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
    }

    override suspend fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private fun decrypt(stored: String): PendingRecovery? = runCatching {
        val raw = Base64.decode(stored, Base64.NO_WRAP)
        val iv = raw.copyOfRange(0, IV_LENGTH)
        val payload = raw.copyOfRange(IV_LENGTH, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        decode(cipher.doFinal(payload).decodeToString())
    }.getOrNull()

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encode(pending: PendingRecovery): String = buildJsonObject {
        put("email", pending.email)
        put("codeVerifier", pending.codeVerifier)
        put("createdAt", pending.createdAt)
    }.toString()

    private fun decode(raw: String): PendingRecovery? {
        val root = Json.parseToJsonElement(raw).jsonObject
        return PendingRecovery(
            email = root["email"]?.jsonPrimitive?.content.orEmpty(),
            codeVerifier = root["codeVerifier"]?.jsonPrimitive?.content.orEmpty(),
            createdAt = root["createdAt"]?.jsonPrimitive?.longOrNull ?: 0L,
        ).takeIf { it.email.isNotBlank() && it.codeVerifier.isNotBlank() }
    }

    private companion object {
        const val KEY = "pending"
        const val KEY_ALIAS = "revibe.account.recovery"
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
