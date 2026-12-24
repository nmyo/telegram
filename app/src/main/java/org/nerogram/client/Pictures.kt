package org.nerogram.client

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.*

internal fun Context.motionEnabled() = android.animation.ValueAnimator.areAnimatorsEnabled() &&
    !getSharedPreferences("appearance", Context.MODE_PRIVATE).getBoolean("power", false)

internal class Pictures(private val client: Client) {
    private val images = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(3))
    fun clear() {
        scope.coroutineContext.cancelChildren()
        images.evictAll()
    }
    inner class Picture(context: Context) : ImageView(context) {
        private var job: Job? = null
        private var key = ""
        private var load: (() -> Unit)? = null
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (drawable == null) load?.invoke()
        }
        override fun onDetachedFromWindow() {
            job?.cancel()
            super.onDetachedFromWindow()
        }
        fun bind(file: Int, edge: Int, failed: (() -> Unit)? = null) {
            val account = client.state.value.account
            val token = "$account:$file:$edge"
            if (key == token && (drawable != null || job?.isActive == true)) return
            key = token
            animate().cancel()
            alpha = 1f
            job?.cancel()
            setImageDrawable(null)
            load = null
            if (file <= 0) return
            load = {
                val cached = images.get(token)
                if (cached != null) setImageBitmap(cached) else {
                    job = scope.launch {
                        if (edge <= 640) delay(75)
                        val path = client.resolve(account, file, if (edge > 640) 24 else 6)
                        val bitmap = path?.let { decodeSample(it, edge) }
                        ensureActive()
                        post {
                            if (token == key && isAttachedToWindow && client.state.value.account == account) {
                                if (bitmap == null) failed?.invoke() else {
                                    if (edge <= 640) images.put(token, bitmap)
                                    setImageBitmap(bitmap)
                                    if (context.motionEnabled()) {
                                        alpha = 0f
                                        animate().alpha(1f).setDuration(140).start()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (isAttachedToWindow) load?.invoke()
        }
    }
    private fun decodeSample(path: String, edge: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeFile(path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > edge) options.inSampleSize *= 2
        return BitmapFactory.decodeFile(path, options)
    }
}
