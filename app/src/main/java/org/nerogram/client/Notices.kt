package org.nerogram.client

import android.app.*
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/** No sender, account or message text on the lock screen. No push token or polling service. */
internal class Notices(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    @Volatile var foreground = false
    private val channel = "incoming"
    fun clear() { manager?.cancelAll() }
    fun update(event: JSONObject) {
        if (event.type != "updateNotificationGroup" || manager == null) return
        val id = event.optInt("notification_group_id")
        if (event.optInt("total_count") == 0) {
            manager.cancel(id)
            return
        }
        val items = event.optJSONArray("added_notifications") ?: return
        if (foreground || (0 until items.length()).none {
            items.optJSONObject(it)?.optJSONObject("type")?.type == "notificationTypeNewMessage"
        }) return
        try {
            if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(NotificationChannel(channel, "新消息", NotificationManager.IMPORTANCE_LOW))
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val tap = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            manager.notify(id, Notification.Builder(context, channel).setContentTitle("nerogram")
                .setContentText("收到新消息").setSmallIcon(R.drawable.nero_cat).setAutoCancel(true)
                .setContentIntent(tap).setVisibility(Notification.VISIBILITY_PRIVATE).build())
        } catch (_: SecurityException) { /* Permission may have been revoked. */ }
    }
}
