package org.nerogram.client

import org.json.JSONObject
import java.io.File

enum class MediaKind { PHOTO, VIDEO, AUDIO, VOICE, DOCUMENT, STICKER }
data class OutgoingFile(val kind: MediaKind, val path: String, val width: Int = 0, val height: Int = 0, val duration: Int = 0)
data class Portrait(val small: Int, val big: Int)
internal fun JSONObject?.portrait(): Portrait? {
    val small = this?.optJSONObject("small")?.optInt("id") ?: 0
    val big = this?.optJSONObject("big")?.optInt("id") ?: 0
    if (small <= 0 && big <= 0) return null
    return Portrait(if (small > 0) small else big, if (big > 0) big else small)
}

data class Attachment(val fileId: Int, val kind: MediaKind, val name: String, val path: String = "", val downloading: Boolean = false,
    val previewId: Int = 0, val spoiler: Boolean = false, val duration: Int = 0, val bytes: Long = 0L, val downloaded: Long = 0L,
    val width: Int = 0, val height: Int = 0, val roundVideo: Boolean = false, val mime: String = "", val fileName: String = "")
data class SavedGif(val fileId: Int, val thumbnail: Int, val name: String, val width: Int, val height: Int, val duration: Int)
data class FavoriteSticker(val fileId: Int, val emoji: String, val width: Int, val height: Int)

internal fun JSONObject.audioLabel(): String {
    val title = optString("title").ifBlank { optString("file_name") }
    return listOf(optString("performer"), title).filter { it.isNotBlank() }.joinToString(" — ")
}
internal fun JSONObject.audioDocument() = optString("mime_type").startsWith("audio/", true) ||
    optString("file_name").substringAfterLast('.', "").lowercase() in setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "aiff", "wma")

internal fun JSONObject.documentKind(): MediaKind {
    val mime = optString("mime_type").substringBefore(';').lowercase()
    val ext = optString("file_name").substringAfterLast('.', "").lowercase()
    return when {
        mime.startsWith("image/") -> MediaKind.PHOTO
        mime.startsWith("video/") -> MediaKind.VIDEO
        mime.startsWith("audio/") -> MediaKind.AUDIO
        mime !in listOf("", "application/octet-stream", "binary/octet-stream") -> MediaKind.DOCUMENT
        ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif") -> MediaKind.PHOTO
        ext in setOf("mp4", "webm", "mkv", "mov", "m4v", "avi", "3gp") -> MediaKind.VIDEO
        audioDocument() -> MediaKind.AUDIO
        else -> MediaKind.DOCUMENT
    }
}

internal fun Attachment.formatLabel(): String {
    val ext = fileName.ifBlank { name }.substringAfterLast('.', "").takeIf {
        it.length in 1..10 && it.all(Char::isLetterOrDigit)
    }?.uppercase()
    return listOfNotNull(ext, mime.takeUnless { it.isBlank() || it == "application/octet-stream" }).joinToString(" · ")
}

internal fun JSONObject.attachment(protectedView: Boolean = false): Attachment? {
    if (!protectedView && optBoolean("is_secret")) return null
    val (kind, key) = when (type) {
        "messagePhoto" -> MediaKind.PHOTO to "photo"
        "messageVideo" -> MediaKind.VIDEO to "video"
        "messageVideoNote" -> MediaKind.VIDEO to "video_note"
        "messageAnimation" -> (if (optJSONObject("animation")?.optString("mime_type") == "video/mp4")
            MediaKind.VIDEO else MediaKind.DOCUMENT) to "animation"
        "messageAudio" -> MediaKind.AUDIO to "audio"
        "messageDocument" -> MediaKind.DOCUMENT to "document"
        "messageVoiceNote" -> MediaKind.VOICE to "voice_note"
        "messageSticker" -> MediaKind.STICKER to "sticker"
        else -> return null
    }
    val media = optJSONObject(key) ?: return null
    val dimensions = if (kind == MediaKind.PHOTO) {
        val sizes = media.optJSONArray("sizes") ?: return null
        (0 until sizes.length()).mapNotNull { sizes.optJSONObject(it) }
            .maxByOrNull { it.optLong("width") * it.optLong("height") } ?: return null
    } else media
    val file = when (kind) {
        MediaKind.PHOTO -> dimensions.optJSONObject("photo")
        MediaKind.VIDEO -> media.optJSONObject(if (key == "animation") "animation" else "video")
        MediaKind.VOICE -> media.optJSONObject("voice")
        else -> media.optJSONObject(key)
    } ?: return null
    val id = file.optInt("id").takeIf { it > 0 } ?: return null
    val preview = when (kind) {
        MediaKind.PHOTO -> media.getJSONArray("sizes").let { sizes ->
            val options = (0 until sizes.length()).mapNotNull { sizes.optJSONObject(it) }
                .filter { (it.optJSONObject("photo")?.optInt("id") ?: 0) > 0 }
                .sortedBy { maxOf(it.optInt("width"), it.optInt("height")) }
            (options.firstOrNull { maxOf(it.optInt("width"), it.optInt("height")) >= 320 } ?: options.lastOrNull())
                ?.getJSONObject("photo")?.optInt("id") ?: 0
        }
        MediaKind.AUDIO -> media.optJSONObject("album_cover_thumbnail")?.optJSONObject("file")?.optInt("id") ?: 0
        else -> media.optJSONObject("thumbnail")?.optJSONObject("file")?.optInt("id") ?: 0
    }
    val actual = if (kind == MediaKind.DOCUMENT) media.documentKind() else kind
    val mime = media.optString("mime_type").ifBlank { if (key == "photo") "image/jpeg" else "" }
    val name = if (actual == MediaKind.AUDIO) media.audioLabel() else media.optString("file_name", media.optString("emoji"))
    return Attachment(id, actual, name, bytes = maxOf(file.optLong("size"), file.optLong("expected_size")),
        previewId = if (protectedView) 0 else preview, spoiler = protectedView || optBoolean("has_spoiler"), duration = media.optInt("duration"),
        width = dimensions.optInt("width"), height = dimensions.optInt("height"), roundVideo = key == "video_note",
        mime = mime, fileName = media.optString("file_name")).updated(file)
}

internal fun Attachment.videoSize(shortSide: Int, tablet: Boolean): Pair<Int, Int> {
    if (roundVideo) return (shortSide * 0.6f).toInt().let { it to it }
    val ratio = if (width > 0 && height > 0) width.toDouble() / height else 16.0 / 9
    val w = if (ratio >= 1 && !tablet) shortSide - 64 else (shortSide * 0.7).toInt()
    val h = (w / ratio).toInt().coerceIn(80, w + 100)
    return (h * ratio + 0.5).toInt().coerceIn(minOf(120, w), w) to h
}

private fun Attachment.updated(file: JSONObject): Attachment {
    val local = file.optJSONObject("local") ?: return this
    return copy(path = if (local.optBoolean("is_downloading_completed")) local.optString("path") else "",
        bytes = maxOf(bytes, file.optLong("size"), file.optLong("expected_size")),
        downloaded = local.optLong("downloaded_size"), downloading = local.optBoolean("is_downloading_active"))
}

internal fun Attachment.visual(): Boolean =
    (kind == MediaKind.PHOTO || kind == MediaKind.VIDEO) && fileId > 0

private fun Screen.mediaMessage(id: Long) = (messages.firstOrNull { it.id == id } ?: shared[id])?.takeIf { it.shareable }

private fun Screen.mediaQueue(): List<Message> = if (shared.isEmpty()) messages else
    (messages + shared.values).distinctBy { it.id }.sortedBy { it.id }

internal fun Screen.playableMedia(expectedAccount: Int, chatId: Long, messageId: Long): Attachment? {
    if (auth != Auth.READY || account != expectedAccount) return null
    val current = if (selected?.id == chatId && selected.kind != ChatKind.SECRET) mediaMessage(messageId) else null
    val pinned = if (activePlayback?.chat == chatId) playbackQueue.firstOrNull { it.id == messageId } else null
    return (current ?: pinned)?.attachment
        ?.takeIf { it.kind in setOf(MediaKind.AUDIO, MediaKind.VOICE, MediaKind.VIDEO) && it.fileId > 0 }
}

internal fun Screen.viewableMedia(expectedAccount: Int, chatId: Long, messageId: Long): Attachment? {
    if (auth != Auth.READY || account != expectedAccount || selected?.id != chatId ||
        selected.kind == ChatKind.SECRET) return null
    return mediaMessage(messageId)?.attachment
        ?.takeIf { it.visual() }
}

// TDLib file IDs are session-local. Use the stable message and media metadata instead.
internal fun PlaybackKey.resumeKey(item: Attachment) =
    "$account:$chat:$message:${item.kind}:${item.duration}:${item.bytes}"

internal fun Screen.audioQueue(key: PlaybackKey): List<Message> {
    val kind = playableMedia(key.account, key.chat, key.message)?.takeIf { it.fileId == key.fileId }?.kind
    if (kind != MediaKind.AUDIO && kind != MediaKind.VOICE) return emptyList()
    val saved = if (activePlayback?.chat == key.chat) playbackQueue else emptyList()
    val queue = if (selected?.id != key.chat) saved else if (saved.isEmpty()) mediaQueue()
        else (mediaQueue() + saved).distinctBy { it.id }.sortedBy { it.id }
    return queue.filter { it.shareable && !it.selfDestruct && it.attachment?.kind == kind && it.attachment.fileId > 0 }
}

internal fun Screen.audioStep(key: PlaybackKey, delta: Int, wrap: Boolean): PlaybackKey? {
    val queue = audioQueue(key)
    val index = queue.indexOfFirst { it.id == key.message }
    if (index < 0) return null
    val target = queue.getOrNull(if (wrap) Math.floorMod(index + delta, queue.size) else index + delta) ?: return null
    return key.copy(message = target.id, fileId = target.attachment!!.fileId)
}

internal fun Screen.adjacentVisual(key: PlaybackKey, next: Boolean): Message? {
    if (!key.validVisual(this)) return null
    val messages = mediaQueue()
    val index = messages.indexOfFirst { it.id == key.message }
    val range = if (next) index + 1 until messages.size else index - 1 downTo 0
    return range.asSequence().map { messages[it] }.firstOrNull {
        it.shareable && it.attachment?.visual() == true
    }
}

internal fun Screen.updateFile(file: JSONObject): Screen {
    val id = file.optInt("id")
    fun Message.refresh() = if (attachment?.fileId == id) copy(attachment = attachment.updated(file)) else this
    val history = if (messages.any { it.attachment?.fileId == id }) messages.map { it.refresh() } else messages
    val indexed = if (shared.values.any { it.attachment?.fileId == id }) shared.mapValues { it.value.refresh() } else shared
    val queue = if (playbackQueue.any { it.attachment?.fileId == id }) playbackQueue.map { it.refresh() } else playbackQueue
    return if (history === messages && indexed === shared && queue === playbackQueue) this
        else copy(messages = history, shared = indexed, playbackQueue = queue)
}

internal fun MediaKind.content(path: String, width: Int, height: Int, duration: Int): JSONObject {
    val file = td("inputFileLocal", "path" to path)
    return when (this) {
        MediaKind.PHOTO -> td("inputMessagePhoto", "photo" to td("inputPhoto", "photo" to file,
            "width" to width, "height" to height))
        MediaKind.VIDEO -> td("inputMessageVideo", "video" to td("inputVideo", "video" to file,
            "width" to width, "height" to height, "duration" to duration))
        MediaKind.AUDIO -> td("inputMessageAudio", "audio" to td("inputAudio",
            "audio" to file, "duration" to duration, "title" to File(path).name, "performer" to ""))
        MediaKind.DOCUMENT -> td("inputMessageDocument", "document" to td("inputDocument",
            "document" to file, "disable_content_type_detection" to true))
        MediaKind.VOICE -> td("inputMessageVoiceNote", "voice_note" to td("inputVoiceNote",
            "voice_note" to file, "duration" to duration, "waveform" to ""))
        MediaKind.STICKER -> error("Use a favorite sticker ID")
    }
}
