package org.nerogram.client

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.imtelega.tgcalls.TgCallsInstance
import org.webrtc.SurfaceViewRenderer

internal class CallWindow(val activity: Activity, val client: Client) {
    private val main = Handler(Looper.getMainLooper())
    private val requestCode = 702
    private var pending: (() -> Unit)? = null
    private var session: Session? = null
    private var ended: Int? = null

    fun dial(person: Person, video: Boolean) {
        if (session != null || client.state.value.call != null) return
        authorize(video) { versions, layer ->
            if (client.state.value.call == null) client.dial(person.id, video, versions, layer)
        }
    }

    private fun required(video: Boolean) = if (video) {
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
    } else arrayOf(Manifest.permission.RECORD_AUDIO)

    private fun granted(video: Boolean) = required(video).all {
        activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private fun authorize(video: Boolean, action: (List<String>, Int) -> Unit) {
        if (pending != null) return
        if (!granted(video)) {
            pending = {
                if (granted(video)) authorize(video, action)
                else message(if (video) "视频通话需要麦克风和相机权限" else "语音通话需要麦克风权限")
            }
            activity.requestPermissions(required(video), requestCode)
            return
        }
        runCatching {
            TgCallsInstance.init(activity.applicationContext)
            val versions = TgCallsInstance.getSupportedVersions().toList()
            check(versions.isNotEmpty())
            action(versions, TgCallsInstance.getMaxLayer())
        }.onFailure { message("无法启动通话引擎") }
    }

    fun permissions(code: Int): Boolean {
        if (code != requestCode) return false
        val resume = pending
        pending = null
        if (!activity.isFinishing && !activity.isDestroyed) resume?.invoke()
        return true
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    // Called on the main thread only while the activity is in the foreground.
    fun render(call: PhoneCall?) {
        if (session?.id != call?.id) {
            session?.release()
            session = null
        }
        if (call == null || call.id == ended || activity.isFinishing || activity.isDestroyed) return
        val current = session ?: Session(call).also { session = it }
        current.update(call)
    }

    fun stop() {
        pending = null
        val call = client.state.value.call
        val current = session
        if (current != null) current.finish(false)
        if (call != null && call.id != ended) {
            ended = call.id
            client.hangup(call.id, 0, 0L, false)
        }
    }

    private inner class Session(call: PhoneCall) : TgCallsInstance.Listener {
        val id = call.id
        private val video = call.video
        private val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
        private val status = TextView(activity).apply { gravity = Gravity.CENTER; textSize = 17f }
        private val stage = FrameLayout(activity)
        private val audio = activity.getSystemService(AudioManager::class.java)!!
        private var previousMode: Int? = null
        private var speaker = false
        private var engine: TgCallsInstance? = null
        private var remote: SurfaceViewRenderer? = null
        private var preview: SurfaceViewRenderer? = null
        private var capturer = 0L
        private var connectedAt = 0L
        private var through = Long.MIN_VALUE
        private var muted = false
        private var cameraOn = true
        private var front = true
        private var accepting = false

        private fun button(label: String, action: () -> Unit) = Button(activity).apply {
            text = label
            setOnClickListener { if (session === this@Session) action() }
        }

        private val answer = button("接听") {
            authorize(video) { versions, layer ->
                val latest = client.state.value.call
                if (session === this && latest != null && latest.id == id && !latest.outgoing && !latest.accepted) {
                    accepting = true
                    update(latest)
                    client.accept(id, versions, layer)
                }
            }
        }
        private val end = button("挂断") { finish(false) }
        private val mic = button("静音") {
            media {
                muted = !muted
                engine?.setMuteMicrophone(muted)
                refreshControls()
            }
        }
        private val camera = button("关闭相机") {
            media {
                cameraOn = !cameraOn
                TgCallsInstance.setVideoCapturerState(capturer, if (cameraOn) TgCallsInstance.VIDEO_ACTIVE else TgCallsInstance.VIDEO_INACTIVE)
                refreshControls()
            }
        }
        private val flip = button("切换镜头") {
            media {
                front = !front
                TgCallsInstance.switchCamera(capturer, if (front) "front" else "back")
                preview?.setMirror(front)
            }
        }

        private fun row(vararg buttons: Button) = LinearLayout(activity).apply {
            for (button in buttons) addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }

        init {
            dialog.setCancelable(false)
            dialog.setContentView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val pad = (16 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
                addView(TextView(activity).apply {
                    text = call.name
                    gravity = Gravity.CENTER
                    textSize = 24f
                    maxLines = 2
                })
                addView(status)
                addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(row(mic, camera, flip))
                addView(row(answer, end))
            })
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            dialog.show()
        }

        private fun refreshControls() {
            mic.visibility = if (engine != null) View.VISIBLE else View.GONE
            mic.text = if (muted) "取消静音" else "静音"
            camera.visibility = if (capturer != 0L) View.VISIBLE else View.GONE
            camera.text = if (cameraOn) "关闭相机" else "开启相机"
            flip.visibility = if (cameraOn) camera.visibility else View.GONE
            preview?.visibility = if (cameraOn) View.VISIBLE else View.INVISIBLE
        }

        fun update(call: PhoneCall) {
            val incoming = !call.outgoing && !call.accepted && !accepting
            answer.visibility = if (incoming) View.VISIBLE else View.GONE
            end.text = if (incoming) "拒绝" else "挂断"
            if (engine == null) status.text = when {
                incoming -> if (video) "视频来电" else "语音来电"
                call.outgoing && call.ready == null -> "正在呼叫…"
                else -> "正在连接…"
            }
            refreshControls()
            if (!call.accepted || call.ready == null) {
                if (engine != null) finish(false)
                return
            }
            media {
                if (engine == null) start(call)
                val before = through
                for (signal in call.signals.sortedBy { it.sequence }) {
                    if (signal.sequence <= through) continue
                    engine!!.receiveSignalingData(signal.data)
                    through = signal.sequence
                }
                if (through != before) client.consumeSignals(id, through)
            }
        }

        private fun media(action: () -> Unit) {
            runCatching(action).onFailure {
                message("通话连接失败")
                finish(true)
            }
        }

        @Suppress("DEPRECATION")
        private fun start(call: PhoneCall) {
            check(granted(video))
            TgCallsInstance.init(activity.applicationContext)
            val config = call.mediaConfig()
            previousMode = audio.mode
            speaker = audio.isSpeakerphoneOn
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            audio.isSpeakerphoneOn = video
            if (video) {
                val context = TgCallsInstance.getSharedEglBase().eglBaseContext
                val output = SurfaceViewRenderer(activity)
                remote = output
                output.init(context, null)
                stage.addView(output, -1, -1)
                val local = SurfaceViewRenderer(activity)
                preview = local
                local.setZOrderMediaOverlay(true)
                local.init(context, null)
                local.setMirror(true)
                val width = (96 * activity.resources.displayMetrics.density).toInt()
                stage.addView(local, FrameLayout.LayoutParams(width, width * 4 / 3, Gravity.TOP or Gravity.END))
                capturer = TgCallsInstance.createVideoCapturer(local, "front")
                check(capturer != 0L)
                TgCallsInstance.setVideoCapturerState(capturer, TgCallsInstance.VIDEO_ACTIVE)
            }
            engine = TgCallsInstance(config, capturer, this)
            remote?.let { engine!!.setIncomingVideoOutput(it) }
            refreshControls()
        }

        fun finish(failed: Boolean) {
            if (session !== this) return
            ended = id
            session = null
            val duration = if (connectedAt == 0L) 0 else ((SystemClock.elapsedRealtime() - connectedAt) / 1000).toInt()
            val relay = runCatching { engine?.getPreferredRelayId() }.getOrNull() ?: 0L
            release()
            client.hangup(id, duration, relay, failed)
        }

        @Suppress("DEPRECATION")
        fun release() {
            if (capturer != 0L) runCatching { TgCallsInstance.setVideoCapturerState(capturer, TgCallsInstance.VIDEO_INACTIVE) }
            runCatching { engine?.stopAndDestroy() }
            if (capturer != 0L) runCatching { TgCallsInstance.destroyVideoCapturer(capturer) }
            runCatching { preview?.release() }
            runCatching { remote?.release() }
            previousMode?.let { mode ->
                runCatching { audio.isSpeakerphoneOn = speaker }
                runCatching { audio.mode = mode }
            }
            dialog.dismiss()
        }

        private fun post(action: () -> Unit) {
            main.post { if (session === this && engine != null) action() }
        }

        override fun onStateUpdated(state: Int) = post {
            when (state) {
                TgCallsInstance.STATE_ESTABLISHED -> {
                    if (connectedAt == 0L) connectedAt = SystemClock.elapsedRealtime()
                    status.text = "通话中"
                }
                TgCallsInstance.STATE_RECONNECTING -> status.text = "正在重新连接…"
                TgCallsInstance.STATE_FAILED -> finish(true)
            }
        }

        override fun onSignalingData(data: ByteArray) = post { client.signal(id, data) }
        override fun onRemoteMediaStateUpdated(audio: Int, video: Int) = post {
            remote?.visibility = if (video == TgCallsInstance.VIDEO_ACTIVE) View.VISIBLE else View.INVISIBLE
        }
        override fun onStopped(debugLog: String?) = post { finish(false) }
        override fun onSignalBarsUpdated(bars: Int) = Unit
        override fun onAudioLevelUpdated(level: Float) = Unit
    }
}
