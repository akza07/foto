package fool.akza.foto.data.similarity

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import fool.akza.foto.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SAF plumbing for the two file-backed grouping state files:
 * [MarkerFileName] (one per group directory) and [LedgerFileName] (one per
 * granted tree root).
 *
 * Every function returns null/false on failure and never throws — the files
 * are regenerable state (the filesystem is the source of truth, the content
 * is a re-derivable snapshot), so a provider error is worth a log line, not
 * a crash. Callers are the recovery paths (move, merge, sync, restore), the
 * candidate hot path never touches this object.
 */
object GroupFileIO {

    /** Group snapshot marker; its existence alone means "this directory is a group". */
    const val MarkerFileName = ".foto_grouping.jsonc"

    /** Rejection ledger at each granted tree root. */
    const val LedgerFileName = ".foto_rejections.jsonc"

    /** MIME used when creating the files; non-media so scanners ignore them. */
    private const val FileMime = "application/json"

    /** Suffix of the staging file written before the rename swap. */
    private const val TmpSuffix = ".tmp"

    /** One child of a directory listing: enough to walk a tree or find a file. */
    data class Child(
        val docId: String,
        val name: String,
        val isDirectory: Boolean,
    )

    /** The tree's root document id ("primary:…"), or null for a malformed grant. */
    fun treeRootDocId(tree: Uri): String? = try {
        DocumentsContract.getTreeDocumentId(tree)
    } catch (_: Exception) {
        null
    }

    /** The document uri for [docId] within [tree]. */
    fun documentUri(tree: Uri, docId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, docId)

    /**
     * The canonical dir path for a SAF document id — the same form
     * [fool.akza.foto.data.canonicalDirPath] derives for media items
     * (volume prefix stripped, no leading/trailing slash), so sync-built
     * group rows key identically to indexer-built ones.
     */
    fun relativeDirPath(docId: String): String = docId.substringAfter(":").trim('/')

    /**
     * Doc id of the child of [parentDocId] named exactly [name], or null.
     *
     * Implemented as a full listing rather than a selection on the children
     * uri: providers are not required to honor selection on child queries,
     * and the callers (marker lookup, sync walk) enumerate the directory
     * anyway.
     */
    suspend fun childDocId(
        context: Context,
        tree: Uri,
        parentDocId: String,
        name: String,
    ): String? = withContext(Dispatchers.IO) {
        children(context, tree, parentDocId)
            ?.firstOrNull { !it.isDirectory && it.name == name }
            ?.docId
    }

    /**
     * One level of children under [parentDocId], or null when the directory
     * cannot be listed (bad grant, provider error). A slow cursor hop is one
     * round trip — callers that walk whole trees must bound their width.
     */
    suspend fun children(
        context: Context,
        tree: Uri,
        parentDocId: String,
    ): List<Child>? = withContext(Dispatchers.IO) {
        runCatching {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val result = ArrayList<Child>()
                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val childName = cursor.getString(nameCol) ?: continue
                    val mime = cursor.getString(mimeCol)
                    result.add(Child(docId, childName, mime == DocumentsContract.Document.MIME_TYPE_DIR))
                }
                result
            }
        }.onFailure { AppLog.w("group files: listing $parentDocId failed", it) }
            .getOrNull()
    }

    /** Reads document [docId] as UTF-8 text, or null when it cannot be read. */
    suspend fun readText(context: Context, tree: Uri, docId: String): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(documentUri(tree, docId))?.use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }
            }.onFailure { AppLog.w("group files: reading $docId failed", it) }
                .getOrNull()
        }

    /**
     * Writes [content] to a document named [name] under [parentDocId].
     *
     * Atomic-ish swap: render to "<name>.tmp" first, then rename onto the
     * final name — a torn write can never leave a half-written final file.
     * When the provider lacks rename support, fall back to delete+recreate.
     * Both routes keep the file regenerable, so failures degrade, never lose
     * data. False (and a log) on failure; never throws.
     */
    suspend fun writeText(
        context: Context,
        tree: Uri,
        parentDocId: String,
        name: String,
        content: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val tmpName = "$name$TmpSuffix"

        // A stale staging file from a previously interrupted write is
        // harmless but clutters the listing — clear it best-effort.
        childDocId(context, tree, parentDocId, tmpName)?.let { stale ->
            delete(context, tree, stale)
        }

        val tmpDocId = runCatching {
            DocumentsContract.createDocument(
                context.contentResolver,
                documentUri(tree, parentDocId),
                FileMime,
                tmpName,
            )?.let { uri -> DocumentsContract.getDocumentId(uri) }
        }.onFailure { AppLog.w("group files: creating $tmpName failed", it) }
            .getOrNull()

        val bytes = content.toByteArray(Charsets.UTF_8)
        if (tmpDocId != null) {
            val written = runCatching {
                context.contentResolver.openOutputStream(documentUri(tree, tmpDocId), "w")?.use { output ->
                    output.write(bytes)
                    output.flush()
                    true
                } ?: false
            }.onFailure { AppLog.w("group files: writing $tmpName failed", it) }
                .getOrDefault(false)

            if (!written) {
                delete(context, tree, tmpDocId)
                return@withContext writeDirect(context, tree, parentDocId, name, bytes)
            }

            // The final name must be free before the swap; the gap between
            // delete and rename is a window without the file, which is fine —
            // the content is re-derivable and the next sync repairs it.
            childDocId(context, tree, parentDocId, name)?.let { old ->
                delete(context, tree, old)
            }
            val renamed = runCatching {
                // renameDocument returns the (possibly new) uri for the
                // renamed document; null means the provider refused.
                DocumentsContract.renameDocument(
                    context.contentResolver,
                    documentUri(tree, tmpDocId),
                    name,
                ) != null
            }.getOrDefault(false)
            if (renamed) return@withContext true

            // No rename support: fall through to delete+recreate below.
            delete(context, tree, tmpDocId)
        }
        writeDirect(context, tree, parentDocId, name, bytes)
    }

    /**
     * Last-resort route: create the final name and stream into it directly.
     * No atomicity — acceptable only because every file this object writes
     * is regenerated wholesale by sync.
     */
    private suspend fun writeDirect(
        context: Context,
        tree: Uri,
        parentDocId: String,
        name: String,
        bytes: ByteArray,
    ): Boolean = withContext(Dispatchers.IO) {
        val docId = runCatching {
            DocumentsContract.createDocument(
                context.contentResolver,
                documentUri(tree, parentDocId),
                FileMime,
                name,
            )?.let { uri -> DocumentsContract.getDocumentId(uri) }
        }.onFailure { AppLog.w("group files: creating $name failed", it) }
            .getOrNull() ?: return@withContext false

        runCatching {
            context.contentResolver.openOutputStream(documentUri(tree, docId), "w")?.use { output ->
                output.write(bytes)
                output.flush()
                true
            } ?: false
        }.onFailure { AppLog.w("group files: writing $name failed", it) }
            .getOrDefault(false)
    }

    /** Deletes document [docId]; false on failure or when it is already gone. */
    suspend fun delete(context: Context, tree: Uri, docId: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, documentUri(tree, docId))
            }.onFailure { AppLog.w("group files: deleting $docId failed", it) }
                .getOrDefault(false)
        }
}
