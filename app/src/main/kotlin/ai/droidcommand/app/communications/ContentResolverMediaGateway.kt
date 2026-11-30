package ai.droidcommand.app.communications

import ai.droidcommand.communications.ContentRef
import ai.droidcommand.communications.ContentRefs
import ai.droidcommand.communications.MediaGateway
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream

/**
 * Victorious Framework: reads a file the owner picked with Android's own folder or file picker. It holds no broad storage
 * permission: the system lets this app read only what the owner chose (the persisted grants from `takePersistableUriPermission`),
 * so a reference outside those picks cannot be read even if something asked. The file-share engine has ALREADY decided yes before
 * this is called; this is the second lock, not the first.
 *
 * Fails closed: an unrecognised reference, a missing grant, an unknown size or any error returns null and nothing is read.
 * Plain file paths are not served (that is File-Manager's job, and its bridge is still a stub). COMPILES; NEVER RUN on a device.
 */
class ContentResolverMediaGateway(private val context: Context) : MediaGateway {
    override fun open(normalizedPath: String): MediaGateway.Blob? {
        val ref = ContentRefs.parse(normalizedPath) ?: return null
        val uri = Uri.parse(ref.canonical)
        return try {
            val resolver = context.contentResolver
            var name = "attachment"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { i -> c.getString(i)?.let { n -> name = n } }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { i -> size = c.getLong(i) }
                }
            }
            if (size < 0) size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            if (size <= 0) return null
            val head = resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(HEAD_BYTES)
                val n = input.read(buf)
                if (n <= 0) ByteArray(0) else buf.copyOf(n)
            } ?: return null
            MediaGateway.Blob(name, resolver.getType(uri), size, head)
        } catch (e: Exception) {
            null
        }
    }

    /** A persisted owner pick must cover the requested document, independently of other app permissions. */
    private fun hasPersistedRead(ref: ContentRef): Boolean = context.contentResolver.persistedUriPermissions.any { permission ->
        if (!permission.isReadPermission) return@any false
        val granted = ContentRefs.parse(permission.uri.toString()) ?: return@any false
        granted.canonical == ref.canonical ||
            (
                granted.treeId != null && granted.docId == null && ref.treeId == granted.treeId && ref.docId != null &&
                    ContentRefs.within(ref, granted, subfolders = true)
            )
    }

    override fun readPayload(normalizedPath: String, maxBytes: Int): MediaGateway.Payload? {
        if (maxBytes !in 1..128 * 1024) return null
        val ref = ContentRefs.parse(normalizedPath) ?: return null
        if (ref.treeId != null && ref.docId == null) return null
        val uri = Uri.parse(ref.canonical)
        return try {
            if (!hasPersistedRead(ref)) return null
            val resolver = context.contentResolver
            var name = "attachment"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { i ->
                        cursor.getString(i)?.let { name = it }
                    }
                    cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let { i ->
                        if (cursor.getLong(i) > maxBytes) return null
                    }
                }
            }
            val mime = resolver.getType(uri)
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size() + 1))
                    if (count < 0) break
                    if (count == 0) {
                        val one = input.read()
                        if (one < 0) break
                        output.write(one)
                    } else {
                        output.write(buffer, 0, count)
                    }
                    if (output.size() > maxBytes) return null
                }
                output.toByteArray()
            } ?: return null
            if (bytes.isEmpty() || !hasPersistedRead(ref)) return null
            MediaGateway.Payload(name, mime, bytes)
        } catch (_: Exception) {
            null
        }
    }

    override fun listChildren(treeRef: String, limit: Int): MediaGateway.Listing? {
        if (limit !in 1..20) return null
        val folder = ContentRefs.parse(treeRef) ?: return null
        val tree = ContentRefs.treeOf(folder.canonical) ?: return null
        val id = folder.docId ?: tree.treeId ?: return null
        if (tree.authority != "com.android.externalstorage.documents" || ContentRefs.isRoot(tree) || !ContentRefs.within(folder, tree, subfolders = true)) return null
        return try {
            if (!hasPersistedRead(folder)) return null
            val uri = Uri.parse(tree.canonical)
            val document = DocumentsContract.buildDocumentUriUsingTree(uri, id)
            // Never treat a regular file as a folder, even if a caller supplies a valid document URI.
            val mimeType = context.contentResolver.query(
                document,
                arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            if (mimeType != DocumentsContract.Document.MIME_TYPE_DIR) return null
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, id)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            val entries = mutableListOf<MediaGateway.Entry>()
            var truncated = false
            context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
                var scanned = 0
                while (cursor.moveToNext()) {
                    if (++scanned > limit || entries.size >= limit) {
                        truncated = true
                        break
                    }
                    val childId = cursor.getString(0) ?: continue
                    val child = ContentRefs.parse(DocumentsContract.buildDocumentUriUsingTree(uri, childId).toString()) ?: continue
                    if (!ContentRefs.directChild(child, folder)) continue
                    val mime = cursor.getString(2)
                    val directory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    entries.add(MediaGateway.Entry(child.canonical, cursor.getString(1).orEmpty(), mime, if (cursor.isNull(3)) null else cursor.getLong(3), directory))
                }
            } ?: return null
            if (!hasPersistedRead(folder)) return null
            MediaGateway.Listing(entries, truncated)
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        /** Enough for every signature the validator knows. */
        const val HEAD_BYTES = 512
    }
}
