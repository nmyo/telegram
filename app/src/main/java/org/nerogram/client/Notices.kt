package org.nerogram.client

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject

internal fun JSONObject.shouldRemind(openChat: Long?): Boolean {
    if (type != "updateNotificationGroup" || optLong("chat_id") == openChat ||
        optLong("notification_sound_id", -1) == 0L) return false
    val items = optJSONArray("added_notifications") ?: return false
    return (0 until items.length()).any {
        items.optJSONObject(it)?.optJSONObject("type")?.type == "notificationTypeNewMessage"
    }
}

internal class Notices(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var visible = false
        private set
    private var toast: Toast? = null
    fun start() { visible = true }
    fun stop() {
        visible = false
        main.removeCallbacksAndMessages(null)
        toast?.cancel()
        toast = null
    }
    fun update(event: JSONObject, openChat: Long?) {
        if (!visible || !event.shouldRemind(openChat)) return
        main.post {
            if (visible) {
                toast?.cancel()
                toast = Toast.makeText(context, "收到新消息", Toast.LENGTH_SHORT).also { it.show() }
            }
        }
    }
}
