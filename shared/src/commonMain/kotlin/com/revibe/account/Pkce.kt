package com.revibe.account

/**
 * RFC 7636 PKCE primitives. The verifier is generated per attempt, never
 * persisted in a recoverable form and never leaves the process except as the
 * SHA-256 challenge sent with the authorization request.
 */
expect fun randomUrlSafeToken(byteCount: Int): String

/** Base64url(SHA-256(value)) without padding, as required for the S256 method. */
expect fun pkceChallengeS256(verifier: String): String
