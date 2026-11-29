package com.revibe.account

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

actual fun randomUrlSafeToken(byteCount: Int): String {
    val buffer = ByteArray(byteCount)
    SecureRandom().nextBytes(buffer)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
}

actual fun pkceChallengeS256(verifier: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray())
    return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
}
