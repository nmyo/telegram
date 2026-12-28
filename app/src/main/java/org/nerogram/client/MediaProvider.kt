package org.nerogram.client

import android.app.Activity
import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

// No filesystem path is accepted from the caller. Grants expire on process death.
class MediaProvider : ContentProvider() {
    companion object {
        private class Grant(val file: File, var opened: (() -> Unit)?)
        private val files = linkedMapOf<Uri, Grant>()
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

        fun grant(context: Context, attachment: Attachment, opened: (() -> Unit)? = null): Uri = synchronized(files) {
            val file = requireNotNull(localFile(context, attachment.path))
            val uri = Uri.parse("content://${context.packageName}.tdmedia/" + UUID.randomUUID())
            if (files.size >= 32) files.remove(files.keys.first())
            files[uri] = Grant(file, opened)
            uri
        }
        internal fun release(uri: Uri) { synchronized(files) { files.remove(uri) } }
        fun clear() = synchronized(files) { files.clear() }
    }

    private fun file(uri: Uri) = synchronized(files) { files[uri]?.file ?: throw FileNotFoundException() }
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        val descriptor = ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
        val opened = synchronized(files) {
            val grant = files[uri]
            grant?.opened.also { grant?.opened = null }
        }
        opened?.invoke()
        return descriptor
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

fun openAttachment(activity: Activity, attachment: Attachment, chatId: Long, messageId: Long) {
    val client = (activity.application as NeroApp).client
    val account = client.state.value.account
    try {
        openExternally(activity, MediaProvider.grant(activity, attachment) {
            if (account == client.state.value.account) client.openContent(chatId, messageId)
        })
    } catch (_: Exception) {
        Toast.makeText(activity, "无法打开附件，请检查文件和查看器", Toast.LENGTH_SHORT).show()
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
