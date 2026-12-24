package org.nerogram.client

import org.json.JSONObject

enum class MediaKind { PHOTO, VIDEO, VOICE, DOCUMENT, STICKER }
data class Attachment(val fileId: Int, val kind: MediaKind, val name: String, val path: String = "", val downloading: Boolean = false)
data class FavoriteSticker(val fileId: Int, val emoji: String, val width: Int, val height: Int)

internal fun JSONObject.attachment(): Attachment? {
    if (optBoolean("is_secret")) return null
    val (kind, key) = when (type) {
        "messagePhoto" -> MediaKind.PHOTO to "photo"
        "messageVideo" -> MediaKind.VIDEO to "video"
        "messageDocument" -> MediaKind.DOCUMENT to "document"
        "messageVoiceNote" -> MediaKind.VOICE to "voice_note"
        "messageSticker" -> MediaKind.STICKER to "sticker"
        else -> return null
    }
    val media = optJSONObject(key) ?: return null
    val file = when (kind) {
        MediaKind.PHOTO -> {
            val sizes = media.optJSONArray("sizes") ?: return null
            (0 until sizes.length()).mapNotNull { sizes.optJSONObject(it) }
                .maxByOrNull { it.optLong("width") * it.optLong("height") }?.optJSONObject("photo")
        }
        MediaKind.VOICE -> media.optJSONObject("voice")
        else -> media.optJSONObject(key)
    } ?: return null
    val id = file.optInt("id").takeIf { it > 0 } ?: return null
    return Attachment(id, kind, media.optString("file_name", media.optString("emoji"))).updated(file)
}

private fun Attachment.updated(file: JSONObject): Attachment {
    val local = file.optJSONObject("local") ?: return this
    return copy(path = if (local.optBoolean("is_downloading_completed")) local.optString("path") else "",
        downloading = local.optBoolean("is_downloading_active"))
}

internal fun Screen.updateFile(file: JSONObject): Screen {
    val id = file.optInt("id")
    if (messages.none { it.attachment?.fileId == id }) return this
    return copy(messages = messages.map {
        if (it.attachment?.fileId == id) it.copy(attachment = it.attachment.updated(file)) else it
    })
}

internal fun MediaKind.content(path: String, width: Int, height: Int, duration: Int): JSONObject {
    val file = td("inputFileLocal", "path" to path)
    return when (this) {
        MediaKind.PHOTO -> td("inputMessagePhoto", "photo" to td("inputPhoto", "photo" to file,
            "width" to width, "height" to height))
        MediaKind.VIDEO -> td("inputMessageVideo", "video" to td("inputVideo", "video" to file,
            "width" to width, "height" to height, "duration" to duration))
        MediaKind.DOCUMENT -> td("inputMessageDocument", "document" to td("inputDocument",
            "document" to file, "disable_content_type_detection" to true))
        MediaKind.VOICE -> td("inputMessageVoiceNote", "voice_note" to td("inputVoiceNote",
            "voice_note" to file, "duration" to duration, "waveform" to ""))
        MediaKind.STICKER -> error("Use a favorite sticker ID")
    }
}
