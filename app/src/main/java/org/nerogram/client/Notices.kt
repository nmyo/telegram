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

internal fun powerActive(threshold: Int, battery: Int) = threshold >= 100 || (threshold > 0 && battery in 0 until threshold)

internal class Notices(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var visible = false
        private set
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    @Volatile var powerSaving = prefs.getBoolean("power", false)
    private var battery = -1
    fun observeBattery() {
        context.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                val scale = intent.getIntExtra("scale", 100)
                if (scale > 0) battery = intent.getIntExtra("level", -1) * 100 / scale
                refreshPower()
            }
        }, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
    }
    fun refreshPower() {
        powerSaving = powerActive(prefs.getInt("powerThreshold", if (prefs.getBoolean("power", false)) 100 else 0), battery)
    }
    private var toast: Toast? = null
    private var started = 0
    fun start() { started++; visible = true }
    fun stop() {
        if (--started > 0) return
        visible = false
        main.removeCallbacksAndMessages(null)
        toast?.cancel()
        toast = null
    }
    fun update(event: JSONObject, openChat: Long?) {
        if (!visible || !event.shouldRemind(openChat)) return
        main.post {
            if (visible && prefs.getBoolean("reminders", true)) {
                val audio = context.getSystemService(android.media.AudioManager::class.java)
                if (prefs.getBoolean("inAppSound", false) && audio.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL) {
                    runCatching { android.media.RingtoneManager.getRingtone(context, android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)?.play() }
                }
                if (prefs.getBoolean("inAppVibrate", false) && audio.ringerMode != android.media.AudioManager.RINGER_MODE_SILENT) {
                    context.getSystemService(android.os.Vibrator::class.java)?.vibrate(
                        android.os.VibrationEffect.createOneShot(80, android.os.VibrationEffect.DEFAULT_AMPLITUDE),
                        android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build())
                }
                toast?.cancel()
                toast = Toast.makeText(context, "收到新消息", Toast.LENGTH_SHORT).also { it.show() }
            }
        }
    }
}
