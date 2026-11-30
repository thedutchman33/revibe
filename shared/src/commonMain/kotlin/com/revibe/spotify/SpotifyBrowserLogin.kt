package com.revibe.spotify

/**
 * Opens the platform's Spotify sign-in surface and returns the session it
 * harvested from the real web player, or null when the user cancels.
 *
 * Desktop uses the bundled WebView2 helper; Android implements sign-in with
 * its own WebView screen. The helper captures `sp_dc`, the `sp_t` device
 * cookie, the web player's live client version and the access token the page
 * minted for itself, so Revibe does not forge `/api/token`.
 */
interface SpotifyBrowserLogin {
    val isAvailable: Boolean

    suspend fun signIn(): SpotifyBrowserSession?
}
