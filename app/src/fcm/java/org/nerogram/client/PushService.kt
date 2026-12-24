package org.nerogram.client

import android.content.Intent
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject

internal object PushProvider {
    const val configured = true
    fun token(callback: (String) -> Unit) {
        runCatching { FirebaseMessaging.getInstance().token.addOnSuccessListener { callback(it) } }
    }
}

class PushService : FirebaseMessagingService() {
    // Never let the SDK auto-display notification payloads, even in the background.
    override fun handleIntent(intent: Intent) {
        if (intent.action == "com.google.android.c2dm.intent.RECEIVE") {
            val extras = intent.extras ?: return
            if (extras.keySet().any { it.startsWith("gcm.n.") || it.startsWith("gcm.notification.") }) return
        }
        super.handleIntent(intent)
    }

    override fun onNewToken(token: String) {
        (application as NeroApp).pushToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["p"].isNullOrBlank()) return
        val payload = JSONObject(message.data).put("google.sent_time", message.sentTime)
        (application as NeroApp).pushMessage(payload.toString())
    }
}
