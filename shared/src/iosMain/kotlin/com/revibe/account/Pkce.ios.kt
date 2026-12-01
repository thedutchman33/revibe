package com.revibe.account

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalForeignApi::class, ExperimentalEncodingApi::class)
actual fun randomUrlSafeToken(byteCount: Int): String {
    require(byteCount > 0) { "A PKCE token must contain at least one byte." }
    val bytes = ByteArray(byteCount)
    bytes.usePinned { pinned ->
        val status = SecRandomCopyBytes(kSecRandomDefault, byteCount.convert(), pinned.addressOf(0))
        check(status == 0) { "The system random generator failed with status $status." }
    }
    return Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
}

@OptIn(ExperimentalForeignApi::class, ExperimentalEncodingApi::class)
actual fun pkceChallengeS256(verifier: String): String {
    val input = verifier.encodeToByteArray()
    val digest = ByteArray(32)
    input.usePinned { pinnedInput ->
        digest.usePinned { pinnedDigest ->
            CC_SHA256(
                pinnedInput.addressOf(0),
                input.size.convert(),
                pinnedDigest.addressOf(0).reinterpret(),
            )
        }
    }
    return Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(digest)
}
