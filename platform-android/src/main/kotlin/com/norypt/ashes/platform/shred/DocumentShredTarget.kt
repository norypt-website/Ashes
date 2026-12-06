package com.norypt.ashes.platform.shred

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.shred.ShredTarget
import com.norypt.ashes.platform.fs.OsBlockFile
import java.io.IOException

/** What the provider told us about a picked document, and whether we can shred it. */
data class DocumentInfo(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String?,
    val flags: Int,
) {
    val canWrite: Boolean get() = flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
    val canDelete: Boolean get() = flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0
    val canRename: Boolean get() = flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0
    val isVirtual: Boolean get() = flags and DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT != 0
    val isDirectory: Boolean get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR

    /**
     * True for files under the phone's own shared storage (the volume that is F2FS on modern
     * devices). The picker reaches that volume through three providers: the external-storage
     * provider (`primary:` document ids), the Downloads provider, and the media provider.
     */
    val onPrimaryStorage: Boolean
        get() = when (uri.authority) {
            EXTERNAL_STORAGE_AUTHORITY -> runCatching { DocumentsContract.getDocumentId(uri).startsWith("primary:") }.getOrDefault(false)
            DOWNLOADS_AUTHORITY, MEDIA_AUTHORITY -> true
            else -> false
        }

    /** Null when the file can be shredded; otherwise the reason, in the user's words. */
    val problem: String?
        get() = when {
            isDirectory -> "Folders are not supported yet. Pick the files inside it."
            isVirtual -> "This is a cloud document with no local bytes. Delete it in that app."
            !canWrite -> "The provider does not allow writing to this file."
            !canDelete -> "The provider does not allow deleting this file."
            sizeBytes < 0 -> "The provider did not report a size."
            else -> null
        }

    val shreddable: Boolean get() = problem == null

    companion object {
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"
        const val MEDIA_AUTHORITY = "com.android.providers.media.documents"
    }
}

object Documents {
    private val COLUMNS = arrayOf(
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_FLAGS,
    )

    /** Queries the provider. Null when the URI is not a document at all. */
    fun describe(context: Context, uri: Uri): DocumentInfo? {
        if (!DocumentsContract.isDocumentUri(context, uri)) return null
        return try {
            context.contentResolver.query(uri, COLUMNS, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return null
                DocumentInfo(
                    uri = uri,
                    name = c.getString(0) ?: "(unnamed)",
                    sizeBytes = if (c.isNull(1)) -1 else c.getLong(1),
                    mimeType = c.getString(2),
                    flags = if (c.isNull(3)) 0 else c.getInt(3),
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * A picked document as the shredder sees it.
 *
 * It is never renamed. A rename gives the document a new URI, and the providers behind the
 * system picker do not extend the app's grant to it: on a Pixel 9 with Android 17 both the
 * Downloads and the device-storage provider answered the next call (second rename or delete)
 * with "Permission Denial", leaving an emptied file with a random name that could no longer be
 * deleted. Deleting is what counts; on F2FS a rename would not reliably erase the old name from
 * the directory block anyway. [rename] stays implemented, following the provider's new URI, for
 * a future provider that keeps access, but [renameKeepsAccess] keeps the shredder from using it.
 */
class DocumentShredTarget(private val resolver: ContentResolver, info: DocumentInfo) : ShredTarget {
    var uri: Uri = info.uri
        private set

    override val displayName: String = info.name
    override val sizeBytes: Long = info.sizeBytes.coerceAtLeast(0)
    private val canRename = info.canRename

    override val renameKeepsAccess: Boolean get() = false

    override fun openReadWrite(): BlockFile {
        // "rw", never "rwt": truncating first would free the blocks before they are overwritten.
        val pfd = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("The provider returned no file descriptor")
        return OsBlockFile(pfd.fileDescriptor) { pfd.close() }
    }

    override fun rename(newName: String): Boolean {
        if (!canRename) return false
        val renamed = try {
            DocumentsContract.renameDocument(resolver, uri, newName)
        } catch (e: Exception) {
            null
        } ?: return false
        uri = renamed
        return true
    }

    override fun delete(): Boolean =
        try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (e: Exception) {
            false
        }
}
