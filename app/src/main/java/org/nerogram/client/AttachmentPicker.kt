package org.nerogram.client

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.DataInputStream
import java.io.File
import java.util.UUID

internal object AttachmentPicker {
    const val LIMIT_MIB = 100
    data class Prepared(val path: String, val width: Int = 0, val height: Int = 0, val duration: Int = 0)

    fun intent(kind: MediaKind, multiple: Boolean = false) = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        addCategory(Intent.CATEGORY_OPENABLE)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        type = when (kind) {
            MediaKind.PHOTO -> if (multiple) {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                "*/*"
            } else "image/*"
            MediaKind.VIDEO -> "video/*"
            MediaKind.AUDIO -> "audio/*"
            MediaKind.VOICE -> {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/ogg", "application/ogg", "audio/opus"))
                "*/*"
            }
            MediaKind.DOCUMENT -> "*/*"
            MediaKind.STICKER -> error("Use favorite stickers")
        }
    }

    suspend fun prepare(context: Context, uri: Uri, kind: MediaKind): Prepared {
        require(uri.scheme == "content")
        val resolver = context.contentResolver
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val limit = LIMIT_MIB * 1024L * 1024L
        val name = resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val size = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (size >= 0 && !cursor.isNull(size)) require(cursor.getLong(size) <= limit)
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index) else null
        }.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_").takeLast(80).trim(' ', '.').ifEmpty { "file" }
        val root = File(context.filesDir, "outbox")
        require(root.canonicalFile.parentFile == context.filesDir.canonicalFile && root.canonicalFile.name == "outbox")
        check(root.isDirectory || root.mkdir())
        val dir = File(root, UUID.randomUUID().toString())
        check(dir.mkdir())
        val file = File(dir, name)
        check(file.canonicalFile.parentFile == dir.canonicalFile && file.createNewFile())
        var complete = false
        try {
            val job = currentCoroutineContext()
            checkNotNull(resolver.openInputStream(uri)).use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(n > 0 && total <= limit)
                        output.write(buffer, 0, n)
                    }
                    require(total > 0)
                }
            }
            job.ensureActive()
            val result = inspect(file, kind)
            job.ensureActive()
            complete = true
            return result
        } finally {
            // Only discard this attempt's private, incomplete copy.
            if (!complete) {
                file.delete()
                dir.delete()
            }
        }
    }

    private fun inspect(file: File, kind: MediaKind): Prepared {
        val path = file.absolutePath
        if (kind == MediaKind.DOCUMENT) return Prepared(path)
        if (kind == MediaKind.PHOTO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            file.inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            return Prepared(path, bounds.outWidth, bounds.outHeight)
        }
        if (kind == MediaKind.VOICE) {
            DataInputStream(file.inputStream()).use { require(it.readInt() == 0x4f676753) } // OggS
            val extractor = MediaExtractor()
            try {
                file.inputStream().use { extractor.setDataSource(it.fd) }
                require(extractor.trackCount == 1 &&
                    extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS)
            } finally {
                extractor.release()
            }
        }
        val media = MediaMetadataRetriever()
        try {
            file.inputStream().use { media.setDataSource(it.fd) }
            fun number(key: Int) = media.extractMetadata(key)?.toIntOrNull() ?: 0
            val ms = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            require(ms > 0)
            val seconds = (ms - 1) / 1000 + 1
            if (kind == MediaKind.AUDIO) {
                require(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" &&
                    media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes")
                return Prepared(path, duration = seconds)
            }
            if (kind == MediaKind.VOICE) return Prepared(path, duration = seconds)
            val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            require(w > 0 && h > 0)
            return if (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0)
                Prepared(path, h, w, seconds) else Prepared(path, w, h, seconds)
        } finally {
            media.release()
        }
    }
}
