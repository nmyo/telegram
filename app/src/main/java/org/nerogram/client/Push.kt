package org.nerogram.client

import org.json.JSONArray
import org.json.JSONObject

/** Owned by one TDLib session, on its receive thread. Never persist tokens or payloads. */
internal class Push(
    private val request: (JSONObject, (JSONObject) -> Unit) -> Unit,
    private val allowed: () -> Boolean,
    private val fetch: ((String) -> Unit) -> Unit
) {
    private class Delivery(val receiver: Long, val payload: String, val done: () -> Unit)
    private val waiting = ArrayDeque<Delivery>()
    private var epoch = 0L
    private var receiver: Long? = null
    private var token: String? = null
    private var enabled = false

    fun enable() {
        if (enabled || !allowed()) return
        enabled = true
        val version = ++epoch
        fetch { if (version == epoch) register(it) }
    }

    fun disable(unregister: Boolean) {
        enabled = false
        epoch++
        token = null
        receiver = null
        while (waiting.isNotEmpty()) waiting.removeFirst().done()
        if (unregister) request(registration("")) {}
    }

    private fun registration(value: String) = td("registerDevice",
        "device_token" to td("deviceTokenFirebaseCloudMessaging", "token" to value, "encrypt" to true),
        "other_user_ids" to JSONArray())

    fun register(value: String) {
        if (!enabled || !allowed() || value.isBlank() || value == token) return
        token = value
        receiver = null
        val version = ++epoch
        request(registration(value)) { result ->
            if (version != epoch) return@request
            receiver = result.receiverId()
            if (receiver == null) token = null
            while (waiting.isNotEmpty()) deliver(waiting.removeFirst())
        }
    }

    fun receive(id: Long, payload: String, done: () -> Unit) {
        val item = Delivery(id, payload, done)
        if (receiver != null) deliver(item)
        else if (waiting.size < 16) waiting.addLast(item)
        else done()
    }

    private fun deliver(item: Delivery) {
        if (!enabled || !allowed() || receiver != item.receiver) return item.done()
        request(td("processPushNotification", "payload" to item.payload)) { item.done() }
    }
}

internal fun JSONObject.receiverId(): Long? = if (type == "pushReceiverId")
    optString("id").toLongOrNull()?.takeIf { it != 0L } else null

// Reuse the generic local notification path without passing push content to the UI.
internal fun JSONObject.forNotices(): JSONObject {
    if (type != "updateNotificationGroup") return this
    val added = optJSONArray("added_notifications") ?: return this
    for (i in 0 until added.length()) {
        val item = added.optJSONObject(i) ?: continue
        val kind = item.optJSONObject("type") ?: continue
        if (kind.type == "notificationTypeNewPushMessage" && !kind.optBoolean("is_outgoing"))
            item.put("type", td("notificationTypeNewMessage"))
    }
    return this
}
