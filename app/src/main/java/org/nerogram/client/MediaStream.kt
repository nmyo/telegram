package org.nerogram.client

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.IOException
import java.io.RandomAccessFile

data class PlaybackKey(val account: Int, val chat: Long, val message: Long, val fileId: Int) {
    internal fun valid(screen: Screen) = screen.auth == Auth.READY && screen.account == account &&
        (screen.activePlayback == this || screen.playableMedia(account, chat, message)?.fileId == fileId)
    internal fun validVisual(screen: Screen) = screen.auth == Auth.READY && screen.account == account &&
        screen.viewableMedia(account, chat, message)?.fileId == fileId
}
data class MediaRange(val path: String, val end: Long, val total: Long)
internal const val MAX_RANGE = 1024 * 1024

// TDLib may have sparse ranges. Neither downloaded_size nor the file length proves readability.
internal fun JSONObject.availableRange(offset: Long, limit: Int): MediaRange? {
    val local = optJSONObject("local") ?: return null
    val path = local.optString("path").takeIf { it.isNotBlank() } ?: return null
    val total = optLong("size")
    if (local.optBoolean("is_downloading_completed")) return MediaRange(path, total, total)
    val start = local.optLong("download_offset")
    val end = start + local.optLong("downloaded_prefix_size")
    if (offset < start || end <= offset) return null
    return MediaRange(path, minOf(end, offset + limit), total)
}

// Keep the same byte offset while TDLib reconnects. Cancellation of the player or
// a seek cancels both the network wait and the outstanding download.
internal suspend fun readMediaRange(state: StateFlow<Screen>, key: PlaybackKey,
                                    read: suspend () -> MediaRange?): MediaRange? {
    while (key.valid(state.value)) {
        read()?.let { return it }
        if (state.value.connection == Connection.READY) return null
        state.first { !key.valid(it) || it.connection == Connection.READY }
    }
    return null
}

internal class MediaStream(private val context: Context, private val client: Client,
                           private val key: PlaybackKey, private val playback: Job) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var position = 0L
    private var end = Long.MAX_VALUE
    private var ready = 0L
    private var input: RandomAccessFile? = null
    private var lastScreen: Screen? = null
    private var ahead: Deferred<MediaRange?>? = null
    override fun getUri() = uri
    private fun checkAccess() {
        val screen = client.state.value
        if (!playback.isActive || (screen !== lastScreen && !key.valid(screen))) throw IOException("Playback ended")
        lastScreen = screen
    }
    private fun request(start: Long, size: Int) = CoroutineScope(playback + Dispatchers.IO).async {
        readMediaRange(client.state, key) { client.mediaRange(key, start, size) }
    }
    private fun refill() {
        checkAccess()
        val part = ahead ?: request(position, 128 * 1024)
        ahead = null
        val range = try { runBlocking { part.await() } }
            catch (e: InterruptedException) { part.cancel(); throw java.io.InterruptedIOException() }
            catch (e: CancellationException) { throw IOException(e) }
            ?: throw IOException("Media range unavailable")
        checkAccess()
        if (range.total > 0) end = minOf(end, range.total)
        if (position >= end) return
        val file = MediaProvider.localFile(context, range.path, key.account) ?: throw IOException("Media moved")
        input?.close()
        input = RandomAccessFile(file, "r")
        input!!.seek(position)
        ready = minOf(range.end, end)
        if (ready <= position) throw IOException("Empty range")
        if (ready < end) ahead = request(ready, minOf(end - ready, MAX_RANGE.toLong()).toInt())
    }
    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        position = spec.position
        end = if (spec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else position + spec.length
        refill()
        uri = spec.uri
        transferStarted(spec)
        return if (end == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else (end - position).coerceAtLeast(0)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        checkAccess()
        if (position >= end) return C.RESULT_END_OF_INPUT
        if (position >= ready) refill()
        if (position >= end) return C.RESULT_END_OF_INPUT
        val count = input!!.read(buffer, offset, minOf(length.toLong(), ready - position).toInt())
        if (count <= 0) throw IOException("Truncated range")
        position += count
        bytesTransferred(count)
        return count
    }
    override fun close() {
        ahead?.cancel()
        ahead = null
        try { input?.close() } finally {
            input = null
            if (uri != null) { uri = null; transferEnded() }
        }
    }
}
