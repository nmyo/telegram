package org.nerogram.client

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

// No filesystem path is accepted from the caller. Grants expire on process death.
class MediaProvider : ContentProvider() {
    companion object {
        private val files = linkedMapOf<Uri, File>()
        internal fun localFile(context: Context, path: String, account: Int? = null): File? {
            if (path.isBlank()) return null
            val root = context.filesDir.canonicalFile
            val file = File(path).canonicalFile
            val dirs = when (account) {
                null -> listOf("media", "media-2", "media-3", "outbox")
                1 -> listOf("media", "outbox")
                2, 3 -> listOf("media-$account", "outbox")
                else -> return null
            }
            return file.takeIf {
                dirs.any { dir -> file.path.startsWith(root.resolve(dir).path + File.separator) } &&
                    file.isFile && file.canRead()
            }
        }

        fun grant(context: Context, attachment: Attachment): Uri = synchronized(files) {
            val file = requireNotNull(localFile(context, attachment.path))
            val uri = Uri.parse("content://${context.packageName}.tdmedia/" + UUID.randomUUID())
            if (files.size >= 32) files.remove(files.keys.first())
            files[uri] = file
            uri
        }
        internal fun release(uri: Uri) { synchronized(files) { files.remove(uri) } }
        fun clear() = synchronized(files) { files.clear() }
    }

    private fun file(uri: Uri) = synchronized(files) { files[uri] ?: throw FileNotFoundException() }
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(file(uri).extension.lowercase()) ?: "application/octet-stream"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
        val f = file(uri)
        val values = mapOf(OpenableColumns.DISPLAY_NAME to f.name, OpenableColumns.SIZE to f.length())
        val keys = projection?.filter { it in values } ?: values.keys.toList()
        return MatrixCursor(keys.toTypedArray()).apply { addRow(keys.map { values[it] }) }
    }
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

fun openAttachment(activity: Activity, attachment: Attachment) {
    try {
        if (attachment.kind == MediaKind.VIDEO) {
            VideoDialog(activity).apply {
                show()
                play(attachment)
            }
            return
        }
        val uri = MediaProvider.grant(activity, attachment)
        when (attachment.kind) {
            MediaKind.AUDIO, MediaKind.VOICE -> playAttachment(activity, attachment, uri)
            else -> openExternally(activity, uri)
        }
    } catch (_: Exception) {
        Toast.makeText(activity, "无法打开附件，请检查文件和查看器", Toast.LENGTH_SHORT).show()
    }
}

private fun playAttachment(activity: Activity, attachment: Attachment, uri: Uri) {
    val player = VideoView(activity)
    val controls = MediaController(activity)
    val frame = FrameLayout(activity).apply {
        val metrics = resources.displayMetrics
        val height = (128 * metrics.density).toInt()
        addView(player, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, height, Gravity.CENTER))
    }
    val dialog = AlertDialog.Builder(activity)
        .setTitle(attachment.name.ifBlank { "音频" })
        .setView(frame)
        .setNegativeButton("关闭", null)
        .setPositiveButton("用其他应用打开") { _, _ -> openExternally(activity, uri) }
        .create()
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    fun release() {
        controls.hide()
        player.setMediaController(null)
        player.stopPlayback()
    }
    dialog.setOnDismissListener { release() }
    fun failed() {
        release()
        if (dialog.isShowing) {
            frame.visibility = android.view.View.GONE
            dialog.setTitle("播放失败，可用其他应用打开")
        }
    }
    player.setMediaController(controls)
    player.setOnPreparedListener {
        // VideoView enables and briefly shows its controller after this callback.
        frame.post {
            if (dialog.isShowing && frame.isAttachedToWindow) {
                controls.hide()
                controls.show(0)
            }
        }
    }
    player.setOnCompletionListener { controls.show(0) }
    player.setOnErrorListener { _, _, _ ->
        player.post { failed() }
        true
    }
    dialog.show()
    try {
        player.setVideoURI(uri)
        player.start()
    } catch (_: Exception) {
        failed()
    }
}

private fun openExternally(activity: Activity, uri: Uri) {
    try {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, activity.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(view, "选择应用打开附件"))
    } catch (_: Exception) {
        Toast.makeText(activity, "无法打开附件，请检查文件和查看器", Toast.LENGTH_SHORT).show()
    }
}
