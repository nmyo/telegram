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
        private val files = linkedMapOf<Uri, File>()
        fun grant(context: Context, attachment: Attachment): Uri = synchronized(files) {
            val file = File(attachment.path).canonicalFile
            require(listOf("media", "media-2", "media-3", "outbox").any {
                file.path.startsWith(context.filesDir.resolve(it).canonicalPath + File.separator)
            } && file.isFile)
            val uri = Uri.parse("content://${context.packageName}.tdmedia/" + UUID.randomUUID())
            if (files.size >= 32) files.remove(files.keys.first())
            files[uri] = file
            uri
        }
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
        val uri = MediaProvider.grant(activity, attachment)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, activity.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(view, "选择应用打开附件"))
    } catch (_: Exception) {
        Toast.makeText(activity, "无法打开附件，请检查文件和查看器", Toast.LENGTH_SHORT).show()
    }
}
