package org.nerogram.client

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC as DOWNLOAD
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK as PLAY
import android.os.Build
import android.os.Handler
import android.os.Looper

// Only the main thread changes the desired service types. TDLib reports aggregate activity.
internal class Transfers(private val app: NeroApp) {
    private val main = Handler(Looper.getMainLooper())
    internal val player = MediaPlayback(app)
    private var playing = false
    private var downloading = false
    private var timedOut = false
    var service: TransferService? = null
    val types get() = (if (downloading && !timedOut) DOWNLOAD else 0) or (if (playing) PLAY else 0)

    fun endSession() {
        MediaProvider.clear()
        main.post {
            downloading = false
            if (player.key != null || player.engine != null) player.close()
            reconcile()
        }
    }
    fun downloads(active: Boolean) {
        main.post {
            downloading = active
            reconcile()
        }
    }
    fun playback(active: Boolean) {
        if (playing == active) return
        playing = active
        reconcile()
    }
    fun timeout() {
        timedOut = true
        reconcile()
    }
    fun retry() {
        timedOut = false
        reconcile()
    }
    private fun reconcile() {
        val running = service
        if (running != null) running.refresh()
        else if (types != 0) {
            // Android can deny a start after the Activity loses visibility. Retry on return.
            try { app.startForegroundService(Intent(app, TransferService::class.java)) }
            catch (_: IllegalStateException) { }
            catch (_: SecurityException) { }
        }
    }
}

class TransferService : Service() {
    private val work get() = (application as NeroApp).transfers
    private val channel = "active_transfers"
    private var foregrounded = false
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        work.service = this
        refresh()
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) { work.timeout() }
    override fun onDestroy() {
        foregrounded = false
        if (work.service === this) work.service = null
        super.onDestroy()
    }
    internal fun refresh() {
        val types = work.types
        if (types == 0) {
            // startForegroundService() can race with the work finishing before onStartCommand().
            // Fulfill the startForeground() contract once, then stop immediately.
            if (!foregrounded) {
                if (!start(0, DOWNLOAD)) return
            }
            work.service = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregrounded = false
            stopSelf()
            return
        }
        start(types, types)
    }
    private fun start(types: Int, serviceType: Int): Boolean {
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(channel, "Nerogram", NotificationManager.IMPORTANCE_LOW))
        val open = Intent(this, if (types and PLAY != 0) PlaybackActivity::class.java else MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val labels = buildList {
            if (types and PLAY != 0) add(ui("播放"))
            if (types and DOWNLOAD != 0) add(ui("下载中…"))
            if (isEmpty()) add(ui("正在处理…"))
        }
        val note = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_popup_sync)
            .setContentTitle("Nerogram").setContentText(labels.joinToString(" · "))
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setOnlyAlertOnce(true).setOngoing(true).apply {
                if (types and PLAY != 0) work.player.session?.sessionToken?.let { setStyle(Notification.MediaStyle().setMediaSession(it)) }
            }.build()
        return try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, serviceType) else startForeground(1, note)
            foregrounded = true
            true
        } catch (_: RuntimeException) {
            work.service = null
            stopSelf()
            false
        }
    }
}
