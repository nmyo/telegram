package org.nerogram.client

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.*

internal fun Context.motionEnabled() = android.animation.ValueAnimator.areAnimatorsEnabled() &&
    !getSharedPreferences("appearance", Context.MODE_PRIVATE).getBoolean("power", false)

// Avatar previews are interactive reads, not background file transfers.
internal const val AVATAR_EDGE = 1024
internal fun picturePriority(edge: Int) = if (edge <= AVATAR_EDGE) 6 else 24

internal class Pictures(private val client: Client) {
    private val images = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8L).coerceIn(12L * 1024 * 1024, 32L * 1024 * 1024).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private var lastFull: Pair<String, Bitmap>? = null
    private val io = Dispatchers.IO.limitedParallelism(3)
    private val scope = CoroutineScope(SupervisorJob() + io)
    fun clear() {
        scope.coroutineContext.cancelChildren()
        images.evictAll()
        lastFull = null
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
        fun bind(file: Int, edge: Int, placeholder: Bitmap? = null, failed: (() -> Unit)? = null) {
            val account = client.state.value.account
            val token = "$account:$file:$edge"
            if (key == token && (file <= 0 || drawable != null || job?.isActive == true)) return
            key = token
            animate().cancel()
            alpha = 1f
            job?.cancel()
            setImageDrawable(null)
            load = null
            if (file <= 0) return
            load = {
                val cached = if (edge <= 640) images.get(token) else lastFull?.takeIf { it.first == token }?.second
                if (cached != null) setImageBitmap(cached) else {
                    if (placeholder != null) setImageBitmap(placeholder)
                    job = scope.launch {
                        if (edge <= 640) delay(75)
                        val bitmap = try {
                            client.resolve(account, file, picturePriority(edge))?.let { decodeSample(it, edge) }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            null
                        }
                        ensureActive()
                        post {
                            if (token == key && isAttachedToWindow && client.state.value.account == account) {
                                if (bitmap == null) failed?.invoke() else {
                                    if (edge <= 640) images.put(token, bitmap)
                                    else lastFull = token to bitmap
                                    setImageBitmap(bitmap)
                                    if (placeholder == null && edge > 640 && context.motionEnabled()) {
                                        alpha = 0f
                                        animate().alpha(1f).setDuration(185).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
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
    suspend fun load(file: Int, edge: Int): Bitmap? {
        if (file <= 0) return null
        val account = client.state.value.account
        val token = "$account:$file:$edge"
        if (edge <= 640) images.get(token)?.let { return it }
        else lastFull?.takeIf { it.first == token }?.second?.let { return it }
        val bitmap = withContext(io) {
            if (edge <= 640) delay(75)
            try {
                client.resolve(account, file, picturePriority(edge))?.let { decodeSample(it, edge) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        } ?: return null
        if (client.state.value.account != account) return null
        if (edge <= 640) images.put(token, bitmap) else lastFull = token to bitmap
        return bitmap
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
