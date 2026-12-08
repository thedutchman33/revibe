package com.revibe.android.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.revibe.android.RevibeApplication

/**
 * Receives FCM token refreshes and foreground/data messages. Notification
 * payloads shown by the system while Revibe is in the background still arrive
 * through MainActivity with the same `revibe_route` extra.
 */
class RevibeMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TOKEN, token).apply()
        // If permission is missing, the token stays cached until the app is
        // opened and the user grants notification access.
        if (!RevibePush.canPost(this)) return
        (application as? RevibeApplication)?.viewModel?.onFcmToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title
            ?: message.data["title"]
            ?: return
        val body = message.notification?.body
            ?: message.data["body"]
            ?: ""
        val route = message.data[RevibePush.EXTRA_ROUTE]
        RevibePush.show(applicationContext, title, body, route)
    }

    companion object {
        const val PREFS = "revibe_push"
        const val KEY_TOKEN = "fcm_token"
    }
}
