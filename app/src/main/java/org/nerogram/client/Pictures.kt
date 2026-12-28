package org.nerogram.client

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.*

internal fun Context.motionEnabled() = android.animation.ValueAnimator.areAnimatorsEnabled() &&
    !(applicationContext as NeroApp).notices.powerSaving &&
        getSharedPreferences("appearance", Context.MODE_PRIVATE).getBoolean("smoothMotion", true)

internal fun Context.loadThumbnails(): Boolean {
    val app = applicationContext as NeroApp
    val prefs = getSharedPreferences("appearance", Context.MODE_PRIVATE)
    return !app.notices.powerSaving && prefs.getBoolean("thumbnails", true) &&
        prefs.getBoolean("thumbs-" + app.network.route.kind, true)
}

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
    fun clear() {
        images.evictAll()
        lastFull = null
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
