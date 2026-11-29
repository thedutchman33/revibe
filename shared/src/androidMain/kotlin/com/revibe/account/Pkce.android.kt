package com.revibe.account

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

actual fun randomUrlSafeToken(byteCount: Int): String {
    val buffer = ByteArray(byteCount)
    SecureRandom().nextBytes(buffer)
    return Base64.encodeToString(buffer, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}

actual fun pkceChallengeS256(verifier: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray())
    return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
