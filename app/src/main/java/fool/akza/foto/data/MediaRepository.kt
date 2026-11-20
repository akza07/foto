package fool.akza.foto.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.content.IntentSender
import fool.akza.foto.AppLog
import fool.akza.foto.R
import fool.akza.foto.data.similarity.GroupFileEntry
import fool.akza.foto.data.similarity.GroupFileIO
import fool.akza.foto.data.similarity.GroupFolders
import fool.akza.foto.data.similarity.GroupJsonc
import fool.akza.foto.data.similarity.GroupSnapshot
import fool.akza.foto.data.similarity.GroupTimestamps
import fool.akza.foto.data.similarity.PerceptualHash
import fool.akza.foto.data.similarity.RejectionEntry
import fool.akza.foto.data.similarity.RejectionLedger
import fool.akza.foto.data.similarity.SimilarityAlgorithm
import fool.akza.foto.data.similarity.SimilarityStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

data class GalleryContent(
    val folders: List<MediaFolder>,
    val looseItems: List<MediaItem>,
    val allItems: List<MediaItem> = emptyList(),
    /**
     * True for the on-disk snapshot painted before the real scan lands: [folders]
     * and [looseItems] are the exact grid to render, while [allItems] is still
     * empty, so the UI must not derive albums from it.
     */
    val provisional: Boolean = false,
)

data class MediaInfo(
    val name: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateAdded: Long,
    val dateModified: Long = 0L,
    val mimeType: String? = null,
    /** Full EXIF/container metadata, grouped for the info sheet. Empty when the
     * file carries none or cannot be read. */
    val metadata: List<MetadataSection> = emptyList(),
)

/** Outcome of a [MediaRepository.delete] attempt. */
sealed interface DeleteResult {
    /** The item was deleted. */
    data object Deleted : DeleteResult
    /** The system requires explicit user consent: launch [intentSender]. */
    data class Consent(val intentSender: android.content.IntentSender) : DeleteResult
    /** Nothing was deleted and there is no consent path (e.g. SAF read-only). */
    data object Failed : DeleteResult
}

/** Outcome of a [MediaRepository.rename] attempt. */
sealed interface RenameResult {
    /** Renamed; [item] carries the new URI and display name. */
    data class Renamed(val item: MediaItem) : RenameResult
    /** The provider requires explicit user consent: launch [intentSender]. */
    data class Consent(val intentSender: IntentSender) : RenameResult
    /** The rename was refused (duplicate name, unsupported provider, ...). */
    data object Failed : RenameResult
}

/** Outcome of a [MediaRepository.moveTo] batch. */
data class MoveResult(
    /** Copied and the source was removed. */
    val moved: Int,
    /** Copied but the source could not be removed (left as a duplicate). */
    val copiedOnly: Int,
) {
    val total: Int get() = moved + copiedOnly
}
/**
 * Outcome of [MediaRepository.moveGroupToFolder]. Partial by design: a group can
 * mix providers, so the caller reports what actually happened.
 */
data class GroupMoveResult(
    /** Moved into the group folder (MediaStore rows relocated, SAF copies with the source deleted). */
    val moved: List<MediaItem> = emptyList(),
    /** Copied into the group folder but the source could not be removed. */
    val copiedOnly: List<MediaItem> = emptyList(),
    /** Not moved at all, with their original identity. */
    val failed: List<MediaItem> = emptyList(),
    /**
     * Set when the system wants write consent before the refused MediaStore
     * rows can be relocated. One sender covers the whole batch, so the caller
     * launches it once and retries only [failed].
     */
    val consent: IntentSender? = null,
    /**
     * The folder that actually ended up owning the group — the requested name
     * with its number advanced when it collided ("Group-1" taken → "Group-2").
     * Null when nothing landed. Toasts and consent retries use this, never
     * the requested name, or the user would be told a folder that is not the
     * one their photos went into.
     */
    val folderName: String? = null,
) {
    val isComplete: Boolean get() = failed.isEmpty() && consent == null && copiedOnly.isEmpty()
}


/**
 * MediaStore's `createDeleteRequest`/`createTrashRequest` only accept URIs from the
 * item-specific collections (Images/Video/Audio), not the generic `Files` collection.
 * Returns the proper collection URI for a media id.
 */
fun mediaCollectionUri(isVideo: Boolean, id: Long): Uri {
    val collection = if (isVideo) {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    return ContentUris.withAppendedId(collection, id)
}

object MediaRepository {

    // Bound for recursive SAF tree browsing to keep load times sane.
    // Note: there is intentionally no item-count cap here — truncating the
    // scan would silently drop photos/videos from the albums view.
    private const val MaxSafDepth = 12

    // "xxx" (not "XXX") always prints a numeric offset, matching the shape
    // GroupTimestamps writes, so registry-derived and fresh timestamps agree.
    private val IsoTimestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    private val MediaProjection = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
        MediaStore.Files.FileColumns.BUCKET_ID,
        MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        MediaStore.Files.FileColumns.RELATIVE_PATH,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.DATE_ADDED,
        MediaStore.Files.FileColumns.DATE_TAKEN,
        MediaStore.Files.FileColumns.MIME_TYPE,
        MediaStore.Files.FileColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.SIZE,
    )

    /**
     * Process-level memo of persisted SAF tree URIs to their MediaStore-relative
     * path (e.g. "content://.../tree/primary%3ADCIM" → "DCIM/").
     *
     * SAF grants change only through user action (a re-pick, a revoke, or the
     * system dropping a stale grant), and the platform restarts the process on
     * app update or low-memory kill, so a value cached here is valid for the
     * life of the process — staleness can only arise across a restart, which
     * clears the map. Failed lookups are deliberately NOT cached: they almost
     * always mean a malformed or not-yet-persisted grant string that can become
     * valid later in the same process, and `ConcurrentHashMap` forbids null
     * values anyway, so only definitive (non-null) resolutions are stored.
     */
    private val treeRelativePathCache = ConcurrentHashMap<String, String>()

    suspend fun load(
        context: Context,
        excludeUris: Set<Uri> = emptySet(),
        excludePaths: Set<String> = emptySet(),
    ): GalleryContent = withContext(Dispatchers.IO) {
        val settings = SettingsRepository.settings.value

        if (settings.requireExplicit) {
            // Allow-list: directly browse each granted SAF tree (the only way to
            // reach .nomedia content, which MediaStore never indexes), plus
            // MediaStore items under the same relative prefixes (deduped).
            val scans = settings.selectedTreeUris.map { treeUri ->
                try {
                    browseTree(context, treeUri)
                } catch (e: Exception) {
                    // Grant expired / provider failure: fall back to the
                    // MediaStore supplement for this tree.
                    AppLog.w("SAF browse failed for $treeUri", e)
                    SafScan(emptyList(), emptySet())
                }
            }
            val safItems = scans.flatMap { it.items }
            val safPaths = safItems.mapNotNull { it.canonicalPath() }.toHashSet()
            // `.nomedia` markers are only observable through SAF. Respect them
            // for the browsed items and the MediaStore supplement alike, so a
            // stale indexed row can't leak through. Empty when the toggle is off.
            val noMediaDirs =
                if (settings.respectNoMedia) scans.flatMap { it.noMediaDirs }.toSet() else emptySet()

            val selectedPrefixes = settings.selectedTreeUris.mapNotNull { treeUri ->
                treeUriToRelativePath(context, treeUri)
            }
            val mediaItems = if (selectedPrefixes.isEmpty()) {
                emptyList()
            } else {
                queryMedia(context)
                    .filter { item ->
                        val p = item.relativePath ?: return@filter false
                        selectedPrefixes.any { p.startsWith(it) }
                    }
                    .filterNot { item -> item.canonicalPath() in safPaths }
            }

            val combined = safItems + mediaItems
            val noMediaFiltered = combined.filterNot { isUnderNoMedia(it.canonicalDirPath(), noMediaDirs) }
            if (noMediaFiltered.size != combined.size) {
                AppLog.w("load: hid ${combined.size - noMediaFiltered.size} item(s) under .nomedia")
            }
            val items = noMediaFiltered.filterNot { it.isExcluded(excludeUris, excludePaths) }
            if (items.size != noMediaFiltered.size) {
                AppLog.w("load: excluded ${noMediaFiltered.size - items.size} suppressed uri(s)")
            }
            buildFolders(
                items,
                settings.sortOrder,
                context.getString(R.string.folder_unknown),
                context.getString(R.string.folder_storage),
            )
        } else {
            // Deny-list: pure MediaStore path. No `.nomedia` filter is needed —
            // MediaStore never indexes content under a `.nomedia` directory, so
            // the system already hides it here. (Marker detection needs SAF and
            // only affects the allow-list browse above.)
            val selectedPrefixes = settings.selectedTreeUris.mapNotNull { uri ->
                treeUriToRelativePath(context, uri)
            }

            val raw = queryMedia(context)
                .filter { item -> passesFilters(item, settings, selectedPrefixes) }
            val items = raw.filterNot { it.isExcluded(excludeUris, excludePaths) }
            if (items.size != raw.size) {
                AppLog.w("load: excluded ${raw.size - items.size} suppressed uri(s)")
            }
            buildFolders(
                items,
                settings.sortOrder,
                context.getString(R.string.folder_unknown),
                context.getString(R.string.folder_storage),
            )
        }
    }

    // ---------------------------------------------------------------------------
    // SAF tree browsing
    //
    // MediaStore never indexes files inside .nomedia directories, so the only way
    // to show them is to enumerate the granted tree directly through the Storage
    // Access Framework. ExternalStorageProvider does NOT hide .nomedia directories
    // when listing children of a granted tree (only Android/data, Android/obb and
    // Android/sandbox are hidden).
    // ---------------------------------------------------------------------------

    /** Media items and `.nomedia`-marked directories found under a granted tree. */
    private data class SafScan(
        val items: List<MediaItem>,
        /** Relative dir paths (e.g. "DCIM/Secret") that contain a `.nomedia`. */
        val noMediaDirs: Set<String>,
    )

    /**
     * Recursively browses a granted SAF tree and returns the image/video items
     * inside it plus the relative paths of its `.nomedia`-marked directories.
     *
     * MediaStore never indexes `.nomedia` markers, so SAF is the only place they
     * are observable; ExternalStorageProvider lists them when enumerating a
     * granted tree. The caller decides whether to honour them
     * (see [isUnderNoMedia]).
     */
    private fun browseTree(context: Context, treeUri: String): SafScan {
        val tree = Uri.parse(treeUri)
        val rootDocId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = rootDocId.substringAfter(":").substringAfterLast("/")
            .ifBlank { context.getString(R.string.folder_storage) }

        val items = mutableListOf<MediaItem>()
        val noMediaDirs = mutableSetOf<String>()
        // Iterative DFS. Each entry: (parentDocId, parentName, depth).
        val stack = ArrayDeque<Triple<String, String, Int>>()
        stack.add(Triple(rootDocId, rootName, 0))

        while (stack.isNotEmpty()) {
            val (parentId, parentName, depth) = stack.removeLast()
            if (depth > MaxSafDepth) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, parentId,
            )
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            context.contentResolver.query(
                childrenUri,
                projection,
                null,
                null,
                null,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val childNames = mutableListOf<String>()
                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol)
                    val name = cursor.getString(nameCol)
                    val mime = cursor.getString(mimeCol)
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    if (name != null) childNames.add(name)

                    if (isDir) {
                        if (docId != null) {
                            stack.add(Triple(docId, name ?: docId, depth + 1))
                        }
                    } else if (mime != null && (mime.startsWith("image/") || mime.startsWith("video/"))) {
                        if (docId == null) continue
                        val mod = if (modCol >= 0) cursor.getLong(modCol) / 1000L else 0L
                        val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                        items.add(
                            MediaItem(
                                id = 0L,
                                uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId),
                                bucketId = parentId,
                                bucketName = parentName,
                                relativePath = null,
                                dateAdded = mod,
                                dateTaken = mod * 1000L,
                                isVideo = mime.startsWith("video/"),
                                displayName = name,
                                safTreeUri = treeUri,
                                mimeType = mime,
                                lastModified = mod,
                                sizeBytes = size,
                            ),
                        )
                    }
                }
                // A `.nomedia` child marks the directory whose children we just
                // listed (parentId embeds its path, e.g. "primary:DCIM/Secret").
                noMediaDirFor(parentId.substringAfter(":").trim('/'), childNames)
                    ?.let { noMediaDirs.add(it) }
            }
        }
        return SafScan(items, noMediaDirs)
    }

    /** Browses a single directory inside a granted SAF tree (no recursion). */
    private fun browseDirectory(context: Context, treeUri: String, docId: String): List<MediaItem> {
        val tree = Uri.parse(treeUri)
        val parentName = docId.substringAfterLast("/")
        val items = mutableListOf<MediaItem>()

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        context.contentResolver.query(
            childrenUri,
            projection,
            null,
            null,
            null,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docIdChild = cursor.getString(idCol)
                val name = cursor.getString(nameCol)
                val mime = cursor.getString(mimeCol)
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                if (isDir) continue
                if (mime != null && (mime.startsWith("image/") || mime.startsWith("video/"))) {
                    if (docIdChild == null) continue
                    val mod = if (modCol >= 0) cursor.getLong(modCol) / 1000L else 0L
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    items.add(
                        MediaItem(
                            id = 0L,
                            uri = DocumentsContract.buildDocumentUriUsingTree(tree, docIdChild),
                            bucketId = docId,
                            bucketName = parentName,
                            relativePath = null,
                            dateAdded = mod,
                            dateTaken = mod * 1000L,
                            isVideo = mime.startsWith("video/"),
                            displayName = name,
                            safTreeUri = treeUri,
                            mimeType = mime,
                            lastModified = mod,
                            sizeBytes = size,
                        ),
                    )
                }
            }
        }
        return items
    }

    /**
     * Resolves a persisted SAF tree URI to a MediaStore relative path (e.g. "DCIM/").
     * Returns null if it can't be resolved.
     *
     * Memoized per process (see [treeRelativePathCache]): the resolution is a
     * pure parse of the tree document id, so every caller that otherwise runs
     * this per tree, per grant, or per group-add tap now shares one result.
     */
    internal fun treeUriToRelativePath(context: Context, treeUri: String): String? {
        treeRelativePathCache[treeUri]?.let { return it }
        return try {
            val uri = Uri.parse(treeUri)
            val docId = DocumentsContract.getTreeDocumentId(uri)
            // docId looks like "primary:DCIM" or "primary:DCIM/Camera".
            val subPath = docId.substringAfter(":", "")
            val raw = subPath.trim('/')
            val relative = if (raw.isEmpty()) "" else raw + "/"
            treeRelativePathCache[treeUri] = relative
            relative
        } catch (e: Exception) {
            null
        }
    }

    suspend fun loadBucket(
        context: Context,
        folder: MediaFolder,
        excludeUris: Set<Uri> = emptySet(),
        excludePaths: Set<String> = emptySet(),
    ): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val sort = SettingsRepository.settings.value.sortOrder
            val safTree = folder.safTreeUri
            val safDoc = folder.safDocId
            val items = if (safTree != null && safDoc != null) {
                // SAF folder (allow-list): browse the exact directory and merge any
                // MediaStore items under the same path (deduped).
                try {
                    val saf = browseDirectory(context, safTree, safDoc)
                    val media = queryMediaByPath(context, folder.bucketId)
                    val safPaths = saf.mapNotNull { it.canonicalPath() }.toHashSet()
                    saf + media.filterNot { it.canonicalPath() in safPaths }
                } catch (e: Exception) {
                    queryMediaByPath(context, folder.bucketId)
                }
            } else if (folder.mediaStoreBucketId != null) {
                // Deny-list MediaStore folder.
                queryMedia(context, folder.mediaStoreBucketId)
            } else {
                // Allow-list folder whose SAF browse failed (grant expired): fall back
                // to MediaStore items under the directory path.
                queryMediaByPath(context, folder.bucketId)
            }
            items.filterNot { it.isExcluded(excludeUris, excludePaths) }.sortedWith(itemComparator(sort))
        }

    /**
     * All items in every visible folder plus all loose items, in one pass.
     * Used to AoT-warm the thumbnail cache so opening any album is instant.
     */
    /**
     * Resolves a single content Uri handed over by another app (VIEW/SEND) into a
     * [MediaItem] so the viewer can open it. Falls back to a minimal item built
     * from the MIME type when no MediaStore row / document metadata is available.
     */
    suspend fun loadItem(context: Context, uri: Uri): MediaItem? =
        withContext(Dispatchers.IO) {
            try {
                val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                val isVideo = mime?.startsWith("video/") == true
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    val name = uri.lastPathSegment?.substringAfterLast('/')
                    MediaItem(
                        id = 0L,
                        uri = uri,
                        bucketId = "",
                        bucketName = "",
                        relativePath = null,
                        dateAdded = 0L,
                        isVideo = isVideo,
                        displayName = name,
                        mimeType = mime,
                    )
                } else {
                    val projection = arrayOf(
                        MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.DATE_ADDED,
                        MediaStore.MediaColumns.DATE_TAKEN,
                        MediaStore.MediaColumns.DATE_MODIFIED,
                        MediaStore.MediaColumns.SIZE,
                        MediaStore.MediaColumns.MIME_TYPE,
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        MediaStore.Files.FileColumns.MEDIA_TYPE,
                    )
                    val fromStore = context.contentResolver.query(
                        uri,
                        projection,
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(0)
                            val name = cursor.getString(1)
                            val added = cursor.getLong(2)
                            val taken = cursor.getLong(3)
                            val modified = cursor.getLong(4)
                            val size = cursor.getLong(5)
                            val m = cursor.getString(6) ?: mime
                            val rel = cursor.getString(7)
                            val type = cursor.getInt(8)
                            MediaItem(
                                id = id,
                                uri = uri,
                                bucketId = rel?.trimEnd('/')?.substringAfterLast('/') ?: "",
                                bucketName = rel?.trimEnd('/')?.substringAfterLast('/') ?: "",
                                relativePath = rel,
                                dateAdded = added,
                                dateTaken = taken,
                                isVideo = type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                                displayName = name,
                                mimeType = m,
                                lastModified = modified,
                                sizeBytes = size,
                            )
                        } else {
                            null
                        }
                    }
                    fromStore ?: MediaItem(
                        id = 0L,
                        uri = uri,
                        bucketId = "",
                        bucketName = "",
                        relativePath = null,
                        dateAdded = 0L,
                        isVideo = isVideo,
                        displayName = uri.lastPathSegment,
                        mimeType = mime,
                    )
                }
            } catch (_: Exception) {
                null
            }
        }

    /** Decodes the full-resolution bitmap for [uri]. */
    suspend fun loadFullBitmap(context: Context, uri: Uri): android.graphics.Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    android.graphics.BitmapFactory.decodeStream(input)
                }
            } catch (e: Exception) {
                null
            }
        }

    /** Reads metadata for the info sheet: file facts plus the embedded EXIF. */
    suspend fun loadInfo(context: Context, item: MediaItem): MediaInfo? =
        withContext(Dispatchers.IO) {
            try {
                val base = loadBaseInfo(context, item)
                base?.copy(
                    metadata = MetadataReader.read(
                        context,
                        item.uri,
                        item.isVideo,
                        base.mimeType ?: item.mimeType,
                    ),
                )
            } catch (e: Exception) {
                null
            }
        }

    /** Name/size/dimensions/dates from MediaStore or the SAF document columns. */
    private fun loadBaseInfo(context: Context, item: MediaItem): MediaInfo? = try {
        if (DocumentsContract.isDocumentUri(context, item.uri)) {
            // SAF item: read document columns directly.
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            context.contentResolver.query(item.uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0) ?: item.uri.lastPathSegment ?: "Unknown"
                    val size = cursor.getLong(1)
                    val lastModified = cursor.getLong(2)
                    val mime = cursor.getString(3)
                    val (w, h) = readDimensions(context, item.uri, mime)
                    val seconds = if (lastModified > 0) lastModified / 1000L else 0L
                    MediaInfo(name, size, w, h, seconds, seconds, mime)
                } else {
                    null
                }
            }
        } else {
            val projection = arrayOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.MIME_TYPE,
            )
            context.contentResolver.query(item.uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0) ?: item.uri.lastPathSegment ?: "Unknown"
                    val size = cursor.getLong(1)
                    val dateAdded = cursor.getLong(2)
                    val dateModified = cursor.getLong(3)
                    var w = cursor.getInt(4)
                    var h = cursor.getInt(5)
                    val mime = cursor.getString(6)
                    if (w <= 0 || h <= 0) {
                        val dims = readDimensions(context, item.uri, mime)
                        w = dims.first
                        h = dims.second
                    }
                    MediaInfo(name, size, w, h, dateAdded, dateModified, mime)
                } else {
                    null
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Best-effort pixel dimensions: MediaMetadataRetriever (rotation-aware) for
     * video, bounds-only decode for images. Returns (0, 0) if unreadable.
     */
    private fun readDimensions(context: Context, uri: Uri, mime: String?): Pair<Int, Int> = try {
        if (mime?.startsWith("video/") == true) {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val w = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
                )?.toIntOrNull() ?: 0
                val h = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
                )?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,
                )?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) h to w else w to h
            } finally {
                runCatching { retriever.release() }
            }
        } else {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, opts)
            }
            opts.outWidth to opts.outHeight
        }
    } catch (_: Exception) {
        0 to 0
    }

    /**
     * Renames [item] to [newDisplayName] (which must include the extension).
     *
     * MediaStore rows are updated through the provider; because the app does not
     * own most files, the system may require a write-consent dialog (returned as
     * [RenameResult.Consent], then retried by the caller). SAF documents rename
     * through their tree grant with [DocumentsContract.renameDocument], which can
     * return a provider-adjusted name/URI (e.g. a “(1)” suffix).
     */
    suspend fun rename(
        context: Context,
        item: MediaItem,
        newDisplayName: String,
    ): RenameResult = withContext(Dispatchers.IO) {
        val name = newDisplayName.trim()
        if (name.isEmpty()) return@withContext RenameResult.Failed
        try {
            if (DocumentsContract.isDocumentUri(context, item.uri)) {
                val renamed = DocumentsContract.renameDocument(context.contentResolver, item.uri, name)
                    ?: return@withContext RenameResult.Failed
                val actualName = runCatching {
                    DocumentsContract.getDocumentId(renamed)
                        .substringAfter(':')
                        .substringAfterLast('/')
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: name
                RenameResult.Renamed(item.copy(uri = renamed, displayName = actualName))
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                }
                // MediaStore items are discovered through the generic `file`
                // collection, which is read-only for apps. Rename through the
                // type-specific collection (the same URI the write-consent
                // request covers), like delete does.
                val uri = if (item.id != 0L) mediaCollectionUri(item.isVideo, item.id) else item.uri
                val updated = context.contentResolver.update(uri, values, null, null)
                if (updated <= 0) {
                    RenameResult.Failed
                } else {
                    RenameResult.Renamed(item.copy(displayName = name))
                }
            }
        } catch (e: android.app.RecoverableSecurityException) {
            // API 29: the provider hands back the exact consent intent to launch.
            RenameResult.Consent(e.userAction.actionIntent.intentSender)
        } catch (e: SecurityException) {
            // API 30+: consent is obtained via MediaStore.createWriteRequest.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    val pending = MediaStore.createWriteRequest(
                        context.contentResolver,
                        listOf(mediaCollectionUri(item.isVideo, item.id)),
                    )
                    RenameResult.Consent(pending.intentSender)
                }.getOrDefault(RenameResult.Failed)
            } else {
                RenameResult.Failed
            }
        } catch (e: Exception) {
            AppLog.w("rename failed for ${item.uri}", e)
            RenameResult.Failed
        }
    }


    /** Removes the media item from the gallery. */
    suspend fun delete(context: Context, item: MediaItem): DeleteResult =
        withContext(Dispatchers.IO) {
            try {
                // Verify, don't trust: some providers report success while only
                // dropping the index row, leaving the bytes to be re-scanned.
                if (deleteOriginal(context, item) && originalGone(context, item)) {
                    DeleteResult.Deleted
                } else {
                    DeleteResult.Failed
                }
            } catch (e: android.app.RecoverableSecurityException) {
                // API 29: the provider hands back the exact consent intent to launch.
                DeleteResult.Consent(e.userAction.actionIntent.intentSender)
            } catch (e: SecurityException) {
                // API 30+: consent is obtained via MediaStore.createDeleteRequest.
                DeleteResult.Failed
            } catch (e: Exception) {
                AppLog.w("delete failed for ${item.uri}", e)
                DeleteResult.Failed
            }
        }

    /**
     * Copies [items] into the directory tree [destTreeUri] (picked by the user
     * via OpenDocumentTree). Returns the number of items copied successfully.
     *
     * Works for both MediaStore and SAF items: each is streamed into a new
     * document created under the destination tree.
     */
    suspend fun copyTo(
        context: Context,
        items: List<MediaItem>,
        destTreeUri: Uri,
        onProgress: (Int) -> Unit = {},
    ): Int =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext 0
            val destDir = rootDocumentOf(context, destTreeUri) ?: return@withContext 0
            var copied = 0
            var processed = 0
            val throttle = ProgressThrottle { onProgress(it) }
            for (item in items) {
                try {
                    if (createAndCopy(context, item, destDir)) copied++
                } catch (e: Exception) {
                    AppLog.w("copy failed for ${item.uri}", e)
                } finally {
                    // Counted even when the copy failed: the caller's bar is
                    // about items left to work through, not items that worked.
                    // Throttled so the bar recomposes on a cadence, not per file.
                    throttle.report(++processed, isFinal = processed == items.size)
                }
            }
            copied
        }

    /**
     * Moves [items] into the directory tree [destTreeUri]: copies each item then
     * deletes the source document (for SAF items). MediaStore sources that can't
     * be deleted directly are left for the caller to request system consent for.
     *
     * Returns [MoveResult]: [MoveResult.moved] were fully moved (copied + source
     * deleted); [MoveResult.copiedOnly] were copied but the original could not be
     * removed, so the caller can tell the user rather than silently duplicating.
     */
    suspend fun moveTo(
        context: Context,
        items: List<MediaItem>,
        destTreeUri: Uri,
        onProgress: (Int) -> Unit = {},
    ): MoveResult =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext MoveResult(0, 0)
            val destDir = rootDocumentOf(context, destTreeUri) ?: return@withContext MoveResult(0, 0)
            var moved = 0
            var copiedOnly = 0
            var processed = 0
            val throttle = ProgressThrottle { onProgress(it) }
            for (item in items) {
                try {
                    if (createAndCopy(context, item, destDir)) {
                        if (deleteSource(context, item)) moved++ else copiedOnly++
                    }
                } catch (e: Exception) {
                    AppLog.w("move failed for ${item.uri}", e)
                } finally {
                    throttle.report(++processed, isFinal = processed == items.size)
                }
            }
            MoveResult(moved, copiedOnly)
        }

    /**
     * Moves a whole duplicate group into a sibling directory named [folderName]
     * under the best (first) item's parent — or, when [destinationDirPath] is
     * given, inside that directory, so a group spanning several source folders
     * lands somewhere the user chose and the app remembers. Grouped media
     * stays in the gallery: the directory gets a `.foto_grouping.jsonc` marker,
     * so its photos are filtered as grouped while membership is just the
     * directory's contents (new similar photos can join it later). Nothing is
     * deleted, nothing is hidden.
     *
     * MediaStore rows relocate with a RELATIVE_PATH update (the platform moves
     * the row and the bytes); SAF items are copied into the created directory
     * document and the source deleted, exactly like [moveTo]. A mixed group is
     * fine: every member lands in the one created folder. One write-consent
     * request covers the refused MediaStore rows.
     *
     * [treeGrant], when it covers the target directory, routes the move through
     * the document provider instead: a persisted SAF grant writes directly, with
     * no per-action system consent, and the moved copies become app-owned so any
     * future action on them is prompt-free too. Items outside the grant keep
     * the MediaStore route.
     */
    suspend fun moveGroupToFolder(
        context: Context,
        items: List<MediaItem>,
        folderName: String,
        /**
         * Canonical directory path the group folder is created in (e.g.
         * "Pictures/Groups"), or null to keep the legacy placement beside the
         * group's best photo.
         */
        destinationDirPath: String? = null,
        /**
         * True for the consent retry: the folder the first round created
         * already exists and the retry must fill it, not fork the group into
         * a second one.
         */
        allowExisting: Boolean = false,
        treeGrant: Uri? = null,
        onProgress: (Int) -> Unit = {},
    ): GroupMoveResult = withContext(Dispatchers.IO) {
        val best = items.firstOrNull()
            ?: return@withContext GroupMoveResult()
        val moved = ArrayList<MediaItem>()
        val copiedOnly = ArrayList<MediaItem>()
        val failed = ArrayList<MediaItem>()
        val consentItems = ArrayList<MediaItem>()
        var api29Consent: IntentSender? = null

        // The chosen destination decides where the folder lives; the legacy
        // default is the best item's parent, which is arbitrary when a group
        // spans directories — the destination exists to make it predictable.
        val dest = destinationDirPath?.trim('/')

        // Directory documents, created once per parent kind (unique name if the
        // provider refuses the exact one). SAF items land under the best item's
        // own tree; grant-covered MediaStore items land under the granted tree —
        // the two only differ when a group mixes sources, and the folder name
        // keeps them a pair either way.
        var safDir: Uri? = null
        var grantDir: Uri? = null
        // Destination mode: the tree the chosen folder was created under, kept
        // for the marker write — the folder is where the group lives even when
        // no member is itself a SAF item.
        var destTree: Uri? = null
        val grantRelPath = treeGrant?.let { treeUriToRelativePath(context, it.toString()) }

        /**
         * Creates the group folder under [parent]. The parent is listed first,
         * because `createDocument` silently auto-renames on some providers —
         * a name is only "free" when the listing says so. A numbered name
         * that is taken advances its number ("Group-1" → "Group-2") rather
         * than growing a " (1)" twin; a custom name keeps the copy-suffix
         * fallback. With [allowExisting] an existing same-named folder is
         * reused — the consent retry's job is to fill the folder the first
         * round created, not to fork the group.
         */
        suspend fun createDirUnder(parent: Uri): Uri? = runCatching {
            val parentDocId = DocumentsContract.getDocumentId(parent)
            val children = GroupFileIO.children(context, parent, parentDocId).orEmpty()
            val takenNames = children.filter { it.isDirectory }.map { it.name }.toSet()

            fun tryName(name: String): Uri? = runCatching {
                DocumentsContract.createDocument(
                    context.contentResolver,
                    parent,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    name,
                )
            }.getOrNull()

            if (allowExisting) {
                children.firstOrNull { it.isDirectory && it.name == folderName }?.let { existing ->
                    return@runCatching DocumentsContract.buildDocumentUriUsingTree(
                        parent, existing.docId,
                    )
                }
            }
            if (folderName !in takenNames) {
                tryName(folderName)?.let { return@runCatching it }
            }
            val prefix = SettingsRepository.settings.value.similarityGroupFolderPrefix
            for (candidate in GroupFolders.collisionCandidates(folderName, prefix, takenNames)) {
                tryName(candidate)?.let { return@runCatching it }
            }
            null
        }.onFailure { e -> AppLog.w("similarity: couldn't create group folder", e) }
            .getOrNull()

        /** The parent document of [dir] under [tree], or null when unreachable. */
        fun dirDocUnder(tree: Uri, dir: String): Uri? = runCatching {
            val treeDocId = DocumentsContract.getTreeDocumentId(tree)
            val volume = treeDocId.substringBefore(":", "")
            val docId = if (volume.isEmpty()) treeDocId else "$volume:$dir"
            DocumentsContract.buildDocumentUriUsingTree(tree, docId)
        }.getOrNull()

        /** True when [tree]'s granted subtree contains [dir]. */
        fun treeCovers(tree: Uri, dir: String): Boolean = runCatching {
            val rel = treeUriToRelativePath(context, tree.toString())?.trim('/') ?: return false
            rel.isBlank() || dir.startsWith(rel, ignoreCase = true)
        }.getOrDefault(false)

        /** Copies [item] into [dir] and deletes the source when the copy lands. */
        fun copyIntoDir(item: MediaItem, dir: Uri?) {
            try {
                if (dir == null || !createAndCopy(context, item, dir)) {
                    failed += item
                } else if (deleteSource(context, item)) {
                    moved += item
                } else {
                    copiedOnly += item
                }
            } catch (e: Exception) {
                AppLog.w("similarity: group move failed for ${item.uri}", e)
                failed += item
            }
        }

        /** True when [treeGrant] covers [item]'s parent directory. */
        fun coveredByGrant(item: MediaItem): Boolean {
            if (treeGrant == null || grantRelPath == null) return false
            if (item.safTreeUri != null) return false
            val dir = item.canonicalDirPath()?.trim('/') ?: return false
            return grantRelPath.isBlank() || dir.startsWith(grantRelPath.trim('/'), ignoreCase = true)
        }

        // The tree document id and its volume split depend only on the grant,
        // not on the item; hoisting them keeps grantParentDoc to the per-item
        // directory lookup only. (The relative path is separately cached in
        // [treeUriToRelativePath].)
        val grantTreeDocId = treeGrant?.let {
            runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull()
        }
        val grantVolume = grantTreeDocId?.substringBefore(":", "")

        /** The parent document under the grant for an item's own directory. */
        fun grantParentDoc(item: MediaItem): Uri? = runCatching {
            val treeDocId = grantTreeDocId ?: return@runCatching null
            val dir = item.canonicalDirPath()?.trim('/') ?: return@runCatching null
            val docId = if (grantVolume.isNullOrEmpty()) treeDocId else "$grantVolume:$dir"
            DocumentsContract.buildDocumentUriUsingTree(treeGrant, docId)
        }.getOrNull()

        if (dest != null) {
            // Destination mode: one folder at the chosen path, reached through
            // whichever granted tree contains it — the items' own trees first,
            // then the covering grant — so every member lands in one place and
            // a covering tree means no system consent at all. A destination no
            // tree reaches keeps the MediaStore route; SAF items cannot follow
            // there and are reported as failed rather than silently split.
            destTree = items.mapNotNull { it.safTreeUri }
                .mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
                .plus(listOfNotNull(treeGrant))
                .firstOrNull { treeCovers(it, dest) }
            safDir = destTree?.let { tree -> dirDocUnder(tree, dest) }?.let { createDirUnder(it) }
        } else {
            if (items.any { it.safTreeUri != null }) {
                safDir = runCatching {
                    val tree = Uri.parse(best.safTreeUri)
                    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, best.bucketId)
                    createDirUnder(parent)
                }.getOrNull()
            }
            if (treeGrant != null && items.any { coveredByGrant(it) }) {
                // The grant route uses each item's own parent so a cross-parent
                // group stays in place; the common single-parent case shares one
                // directory because every item resolves to the same document.
                var created: Uri? = null
                for (item in items) {
                    if (!coveredByGrant(item)) continue
                    val parent = grantParentDoc(item) ?: continue
                    if (created == null) created = createDirUnder(parent)
                    if (created == null) break
                }
                grantDir = created
            }
        }

        // The folder's real name once the provider had its say: a numbered
        // collision may have advanced it ("Group-1" taken → "Group-2").
        // Everything downstream — the MediaStore fallback target, the result
        // the toasts report, the consent retry — must agree on this name or
        // the group splits into two folders.
        fun dirNameOf(dir: Uri?): String? = dir?.let {
            runCatching { DocumentsContract.getDocumentId(it) }.getOrNull()
                ?.substringAfter(':')
                ?.substringAfterLast('/')
        }
        val effectiveName = dirNameOf(safDir) ?: dirNameOf(grantDir) ?: folderName
        val mediaStoreTarget = if (dest != null) {
            if (dest.isBlank()) "$effectiveName/" else "$dest/$effectiveName/"
        } else {
            best.relativePath
                ?.trimEnd('/')
                ?.let { dir -> if (dir.isBlank()) "$effectiveName/" else "$dir/$effectiveName/" }
        }

        var processed = 0
        val throttle = ProgressThrottle { onProgress(it) }
        for (item in items) {
            try {
                if (dest != null) {
                    // One folder, one route: SAF-reachable destinations take
                    // every item through the document provider; the rest fall
                    // back to MediaStore, where only MediaStore items can go.
                    if (safDir != null) {
                        copyIntoDir(item, safDir)
                    } else if (item.safTreeUri != null) {
                        failed += item
                    } else if (mediaStoreTarget != null) {
                        try {
                            val values = ContentValues().apply {
                                put(MediaStore.MediaColumns.RELATIVE_PATH, mediaStoreTarget)
                            }
                            val uri = if (item.id != 0L) mediaCollectionUri(item.isVideo, item.id) else item.uri
                            if (context.contentResolver.update(uri, values, null, null) > 0) {
                                moved += item
                            } else {
                                failed += item
                            }
                        } catch (e: android.app.RecoverableSecurityException) {
                            // API 29: the provider hands back the exact consent intent.
                            consentItems += item
                            if (api29Consent == null) api29Consent = e.userAction.actionIntent.intentSender
                        } catch (e: SecurityException) {
                            // API 30+: consent is obtained via one createWriteRequest below.
                            consentItems += item
                        } catch (e: Exception) {
                            AppLog.w("similarity: group move failed for ${item.uri}", e)
                            failed += item
                        }
                    } else {
                        failed += item
                    }
                } else if (item.safTreeUri != null) {
                    copyIntoDir(item, safDir)
                } else if (coveredByGrant(item) && grantDir != null) {
                    copyIntoDir(item, grantDir)
                } else {
                    if (mediaStoreTarget == null) {
                        failed += item
                        continue
                    }
                    try {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.RELATIVE_PATH, mediaStoreTarget)
                        }
                        val uri = if (item.id != 0L) mediaCollectionUri(item.isVideo, item.id) else item.uri
                        if (context.contentResolver.update(uri, values, null, null) > 0) {
                            moved += item
                        } else {
                            failed += item
                        }
                    } catch (e: android.app.RecoverableSecurityException) {
                        // API 29: the provider hands back the exact consent intent.
                        consentItems += item
                        if (api29Consent == null) api29Consent = e.userAction.actionIntent.intentSender
                    } catch (e: SecurityException) {
                        // API 30+: consent is obtained via one createWriteRequest below.
                        consentItems += item
                    } catch (e: Exception) {
                        AppLog.w("similarity: group move failed for ${item.uri}", e)
                        failed += item
                    }
                }
            } finally {
                // Reported even for a consent-blocked or failed item: the
                // caller's bar tracks items left to work through. Throttled so
                // the bar recomposes on a cadence, not once per moved file.
                throttle.report(++processed, isFinal = processed == items.size)
            }
        }

        // Landed items make this directory a group: the marker file records the
        // membership and provenance, and the registry rows are only a cache of
        // it. Consent-refused items are not landed yet, so their retry registers
        // them instead.
        val landed = moved + copiedOnly
        if (landed.isNotEmpty()) {
            runCatching {
                registerNewGroup(
                    context = context,
                    landed = landed,
                    best = best,
                    mediaStoreTarget = mediaStoreTarget?.trim('/'),
                    safTree = destTree
                        ?: best.safTreeUri?.let { runCatching { Uri.parse(it) }.getOrNull() },
                    safDir = safDir,
                    grantTree = if (destTree == null) treeGrant else null,
                    grantDir = if (destTree == null) grantDir else null,
                    // Destination mode landed everything through safDir when the
                    // destination was SAF-reachable; the marker belongs there.
                    allLandedInSafDir = destTree != null && safDir != null,
                )
            }.onFailure { e -> AppLog.w("similarity: registering the group failed", e) }
        }

        // API 30+ prefers one createWriteRequest for the whole set: the
        // per-item RecoverableSecurityException sender is legacy, and some
        // providers hand one back that resolves to an instant cancel instead
        // of a dialog. API 29 has no batch request, so the first item's sender
        // stands in for the set there.
        var consent: IntentSender? = null
        if (consentItems.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pendingUris = consentItems
                .filter { !DocumentsContract.isDocumentUri(context, it.uri) }
                .map { if (it.id != 0L) mediaCollectionUri(it.isVideo, it.id) else it.uri }
                .distinct()
            if (pendingUris.isNotEmpty()) {
                consent = runCatching {
                    MediaStore.createWriteRequest(context.contentResolver, pendingUris).intentSender
                }.getOrNull()
            }
        }
        if (consent == null) consent = api29Consent
        failed += consentItems

        GroupMoveResult(
            moved = moved,
            copiedOnly = copiedOnly,
            failed = failed,
            consent = consent,
            // The folder that actually owns the landed photos — the requested
            // name with its number advanced when it collided.
            folderName = if (landed.isNotEmpty()) effectiveName else null,
        )
    }

    /**
     * The next free "<prefix>-N" number under [dirPath] (canonical, e.g.
     * "Pictures"): one more than the highest existing sibling. Names come from
     * the providers rather than the library, so every existing group folder
     * counts toward the next number and the pre-filled default never
     * collides. The MediaStore view covers ordinary folders; every granted
     * tree containing [dirPath] is listed too, so SAF-only folders count as
     * well. A null or root [dirPath] reports 1 — a root scan has no pattern
     * to match, and the creation-time increment covers the miss.
     */
    suspend fun nextGroupFolderNumber(
        context: Context,
        dirPath: String?,
        prefix: String,
    ): Int = withContext(Dispatchers.IO) {
        if (dirPath.isNullOrBlank()) return@withContext 1
        var max = 0
        runCatching {
            val pattern = escapeLikePath("$dirPath/$prefix") + "%"
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.Files.FileColumns.RELATIVE_PATH),
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'",
                arrayOf(pattern),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val dir = cursor.getString(0)?.trim('/') ?: continue
                    max = maxOf(max, GroupFolders.folderNumber(dir.substringAfterLast('/'), prefix) ?: 0)
                }
            }
        }.onFailure { e -> AppLog.w("similarity: couldn't list group folders", e) }

        // SAF-only folders never show up in MediaStore: list the directory
        // under every granted tree that contains it.
        val trees = runCatching {
            SettingsRepository.groupTreeUris() + SettingsRepository.settings.value.selectedTreeUris
        }.getOrDefault(emptyList())
        for (tree in trees) {
            runCatching {
                val treeUri = Uri.parse(tree)
                val rel = treeUriToRelativePath(context, tree)?.trim('/') ?: return@runCatching
                if (rel.isNotBlank() && !dirPath.startsWith(rel, ignoreCase = true)) return@runCatching
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val volume = treeDocId.substringBefore(":", "")
                val docId = if (volume.isEmpty()) treeDocId else "$volume:$dirPath"
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                context.contentResolver.query(
                    children,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) != DocumentsContract.Document.MIME_TYPE_DIR) continue
                        max = maxOf(max, GroupFolders.folderNumber(cursor.getString(0) ?: "", prefix) ?: 0)
                    }
                }
            }.onFailure { e -> AppLog.w("similarity: couldn't list group folders", e) }
        }
        max + 1
    }

    /**
     * Moves [items] into the existing group directory [groupDirPath] — the
     * rule-3 grow path, where new photos join a group instead of creating a
     * second folder.
     *
     * No directory is created: the target document is resolved under the item's
     * own SAF tree or [treeGrant], falling back to MediaStore's RELATIVE_PATH
     * when neither covers the item. After a successful move the member rows and
     * the snapshot are rewritten wholesale from store state, so the file keeps
     * mirroring what the directory actually contains.
     */
    suspend fun moveItemsIntoGroupDir(
        context: Context,
        items: List<MediaItem>,
        groupDirPath: String,
        treeGrant: Uri? = null,
        onProgress: (Int) -> Unit = {},
    ): GroupMoveResult = withContext(Dispatchers.IO) {
        val dirPath = groupDirPath.trim('/')
        if (items.isEmpty() || dirPath.isEmpty()) {
            return@withContext GroupMoveResult(failed = items)
        }
        val moved = ArrayList<MediaItem>()
        val copiedOnly = ArrayList<MediaItem>()
        val failed = ArrayList<MediaItem>()
        val consentItems = ArrayList<MediaItem>()
        var api29Consent: IntentSender? = null

        val grantRelPath = treeGrant?.let { treeUriToRelativePath(context, it.toString()) }

        /** True when [treeGrant] covers [item]'s parent directory. */
        fun coveredByGrant(item: MediaItem): Boolean {
            if (treeGrant == null || grantRelPath == null) return false
            if (item.safTreeUri != null) return false
            val dir = item.canonicalDirPath()?.trim('/') ?: return false
            return grantRelPath.isBlank() || dir.startsWith(grantRelPath.trim('/'), ignoreCase = true)
        }

        // Resolving by listing proves the group directory still exists: a stale
        // registry row must fail the item, never scatter it into another folder.
        val resolvedDirs = HashMap<String, Uri?>()
        suspend fun dirUnder(tree: Uri): Uri? {
            val key = tree.toString()
            if (resolvedDirs.containsKey(key)) return resolvedDirs[key]
            val uri = runCatching {
                val treeDocId = DocumentsContract.getTreeDocumentId(tree)
                val volume = treeDocId.substringBefore(":", "")
                val docId = if (volume.isEmpty()) dirPath else "$volume:$dirPath"
                if (GroupFileIO.children(context, tree, docId) == null) {
                    null
                } else {
                    DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                }
            }.getOrNull()
            resolvedDirs[key] = uri
            return uri
        }

        var processed = 0
        val throttle = ProgressThrottle { onProgress(it) }
        for (item in items) {
            try {
                if (item.safTreeUri != null) {
                    val tree = runCatching { Uri.parse(item.safTreeUri) }.getOrNull()
                    val dir = tree?.let { dirUnder(it) }
                    if (dir == null) {
                        failed += item
                    } else {
                        try {
                            if (createAndCopy(context, item, dir)) {
                                if (deleteSource(context, item)) moved += item else copiedOnly += item
                            } else {
                                failed += item
                            }
                        } catch (e: Exception) {
                            AppLog.w("similarity: group-add failed for ${item.uri}", e)
                            failed += item
                        }
                    }
                } else if (coveredByGrant(item) && treeGrant != null) {
                    val dir = dirUnder(treeGrant)
                    if (dir == null) {
                        failed += item
                    } else {
                        try {
                            if (createAndCopy(context, item, dir)) {
                                if (deleteSource(context, item)) moved += item else copiedOnly += item
                            } else {
                                failed += item
                            }
                        } catch (e: Exception) {
                            AppLog.w("similarity: group-add failed for ${item.uri}", e)
                            failed += item
                        }
                    }
                } else {
                    try {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dirPath/")
                        }
                        val uri = if (item.id != 0L) mediaCollectionUri(item.isVideo, item.id) else item.uri
                        if (context.contentResolver.update(uri, values, null, null) > 0) {
                            moved += item
                        } else {
                            failed += item
                        }
                    } catch (e: android.app.RecoverableSecurityException) {
                        consentItems += item
                        if (api29Consent == null) api29Consent = e.userAction.actionIntent.intentSender
                    } catch (e: SecurityException) {
                        consentItems += item
                    } catch (e: Exception) {
                        AppLog.w("similarity: group-add failed for ${item.uri}", e)
                        failed += item
                    }
                }
            } finally {
                throttle.report(++processed, isFinal = processed == items.size)
            }
        }

        // Same consent aggregation as [moveGroupToFolder]: one batch request on
        // API 30+, the first per-item sender on API 29.
        var consent: IntentSender? = null
        if (consentItems.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pendingUris = consentItems
                .filter { !DocumentsContract.isDocumentUri(context, it.uri) }
                .map { if (it.id != 0L) mediaCollectionUri(it.isVideo, it.id) else it.uri }
                .distinct()
            if (pendingUris.isNotEmpty()) {
                consent = runCatching {
                    MediaStore.createWriteRequest(context.contentResolver, pendingUris).intentSender
                }.getOrNull()
            }
        }
        if (consent == null) consent = api29Consent
        failed += consentItems

        val landed = moved + copiedOnly
        if (landed.isNotEmpty()) {
            runCatching {
                val settings = SettingsRepository.settings.value
                val algorithm = settings.similarityAlgorithm
                val signatures = SimilarityStore.signatures(context)
                val now = System.currentTimeMillis()

                val markerTree = landed.firstNotNullOfOrNull { it.safTreeUri }?.let { raw ->
                    runCatching { Uri.parse(raw) }.getOrNull()
                } ?: treeGrant
                val markerDir = markerTree?.let { dirUnder(it) }
                val markerDocId = markerDir?.let {
                    runCatching { DocumentsContract.getDocumentId(it) }.getOrNull()
                }

                // The marker names the copy the group already treats as best;
                // adopting it keeps growing the group from demoting a curated
                // best. Adoption safety: a directory the DB does not know yet
                // is still a group on disk.
                val previous = if (markerTree != null && markerDocId != null) {
                    GroupFileIO.childDocId(
                        context,
                        markerTree,
                        markerDocId,
                        GroupFileIO.MarkerFileName,
                    )?.let { GroupFileIO.readText(context, markerTree, it) }
                        ?.let { GroupJsonc.parseGroupSnapshot(it) }
                } else {
                    null
                }

                val existing = SimilarityStore.group(context, dirPath)
                val groupId = existing?.groupId ?: SimilarityStore.upsertGroup(
                    context,
                    dirPath,
                    markerWritten = markerDir != null,
                    formatVersion = GroupJsonc.FormatVersion,
                ) ?: return@runCatching

                val known = SimilarityStore.groupMembers(context, groupId)
                val previousBest = previous?.best
                    ?.takeIf { name -> known.any { it.relPath == name } }
                val bestName = previousBest
                    ?: bestMemberName(known, signatures)
                    ?: landed.first().let { it.displayName ?: it.uri.lastPathSegment.orEmpty() }
                val bestUri = known.firstOrNull { it.relPath == bestName }?.uri
                    ?: landed.firstOrNull {
                        (it.displayName ?: it.uri.lastPathSegment) == bestName
                    }?.uri?.toString()
                val bestHash = bestUri?.let { signatures[it]?.hashFor(algorithm) }
                    ?: signatures[landed.first().uri.toString()]?.hashFor(algorithm)

                val addedAt = System.currentTimeMillis()
                val newMembers = landed.map { item ->
                    memberEntry(
                        item = item,
                        relPath = item.displayName ?: item.uri.lastPathSegment.orEmpty(),
                        score = similarityScore(
                            signatures,
                            item.uri.toString(),
                            bestHash,
                            algorithm,
                        ),
                        addedAt = addedAt,
                    )
                }
                SimilarityStore.upsertGroupMembers(context, groupId, newMembers)

                val members = SimilarityStore.groupMembers(context, groupId)
                val finalBest = bestName
                    .takeIf { name -> members.any { it.relPath == name } }
                    ?: bestMemberName(members, signatures)
                val snapshot = groupSnapshot(
                    settings = settings,
                    created = epochIso(existing?.createdAt ?: now),
                    updated = GroupTimestamps.now(),
                    best = finalBest,
                    files = members.map {
                        GroupFileEntry(it.relPath, it.score, epochIso(it.addedAt))
                    },
                )
                val content = GroupJsonc.renderGroupSnapshot(snapshot)

                var written = false
                if (markerTree != null && markerDocId != null) {
                    // Rendering is deterministic, so identical bytes mean the
                    // file already mirrors the store and a rewrite would only
                    // churn the folder.
                    val currentDoc = GroupFileIO.childDocId(
                        context,
                        markerTree,
                        markerDocId,
                        GroupFileIO.MarkerFileName,
                    )
                    val current = currentDoc?.let {
                        GroupFileIO.readText(context, markerTree, it)
                    }
                    written = if (current == content) {
                        true
                    } else {
                        GroupFileIO.writeText(
                            context,
                            markerTree,
                            markerDocId,
                            GroupFileIO.MarkerFileName,
                            content,
                        )
                    }
                }
                if (written) SimilarityStore.upsertMarkerCache(context, mapOf(dirPath to true))
            }.onFailure { e -> AppLog.w("similarity: growing group '$dirPath' failed", e) }
        }

        GroupMoveResult(
            moved = moved,
            copiedOnly = copiedOnly,
            failed = failed,
            consent = consent,
        )
    }

    // ---------------------------------------------------------------------------
    // Group files
    // ---------------------------------------------------------------------------

    /**
     * Registers a freshly created group folder: one marker file (when SAF can
     * reach the folder), the registry row and one member per landed item.
     *
     * The folder is the source of truth, so a move that had no SAF route at all
     * still gets registry rows — it is simply not portable ("index-only") until
     * a grant exists.
     */
    private suspend fun registerNewGroup(
        context: Context,
        landed: List<MediaItem>,
        best: MediaItem,
        mediaStoreTarget: String?,
        safTree: Uri?,
        safDir: Uri?,
        grantTree: Uri?,
        grantDir: Uri?,
        /**
         * True when every landed item was copied into [safDir] (destination
         * mode): the folder is then provably where the group lives, even when
         * no member is itself a SAF item, so the SAF route is taken without the
         * landed-SAF check that guards the legacy best-parent placement.
         */
        allLandedInSafDir: Boolean = false,
    ) {
        val safDocId = safDir?.let {
            runCatching { DocumentsContract.getDocumentId(it) }.getOrNull()
        }
        val grantDocId = grantDir?.let {
            runCatching { DocumentsContract.getDocumentId(it) }.getOrNull()
        }

        // One directory owns the group, mirroring the move: SAF members land in
        // the folder created under their own tree, grant-covered members in the
        // folder created under the grant. A mixed group registers under the SAF
        // copy (the same-name folders keep the pair together). The landed-SAF
        // check keeps a legacy move whose SAF leg failed from registering an
        // empty folder; destination mode bypasses it because every landed item
        // went through that one folder.
        val route: Pair<Uri, String>? = when {
            safTree != null && safDocId != null &&
                (allLandedInSafDir || landed.any { it.safTreeUri != null }) ->
                safTree to safDocId
            grantTree != null && grantDocId != null ->
                grantTree to grantDocId
            else -> null
        }
        val dirPath = route?.let { GroupFileIO.relativeDirPath(it.second) }
            ?: mediaStoreTarget?.takeIf { it.isNotBlank() }
            ?: return

        val settings = SettingsRepository.settings.value
        val algorithm = settings.similarityAlgorithm
        val signatures = SimilarityStore.signatures(context)
        val bestHash = signatures[best.uri.toString()]?.hashFor(algorithm)
        val addedAt = System.currentTimeMillis()
        val members = landed.map { item ->
            memberEntry(
                item = item,
                // Files land directly in the group folder, so the display name
                // is already the path relative to it.
                relPath = item.displayName ?: item.uri.lastPathSegment.orEmpty(),
                score = similarityScore(signatures, item.uri.toString(), bestHash, algorithm),
                addedAt = addedAt,
            )
        }

        var markerWritten = false
        if (route != null) {
            val now = GroupTimestamps.now()
            val snapshot = groupSnapshot(
                settings = settings,
                created = now,
                updated = now,
                best = best.displayName,
                files = members.map { GroupFileEntry(it.relPath, it.score, now) },
            )
            markerWritten = GroupFileIO.writeText(
                context,
                route.first,
                route.second,
                GroupFileIO.MarkerFileName,
                GroupJsonc.renderGroupSnapshot(snapshot),
            )
        }

        val existing = SimilarityStore.group(context, dirPath)
        val groupId = when {
            // A consent retry lands in a folder an earlier round already
            // registered (MediaStore-only, so no marker this round): keep the
            // existing row's marker state instead of downgrading it.
            existing != null && !markerWritten -> existing.groupId
            else -> SimilarityStore.upsertGroup(
                context,
                dirPath,
                markerWritten = markerWritten,
                formatVersion = GroupJsonc.FormatVersion,
            ) ?: return
        }
        SimilarityStore.upsertGroupMembers(context, groupId, members)
        if (markerWritten) {
            SimilarityStore.upsertMarkerCache(context, mapOf(dirPath to true))
        }
    }

    /** One registry member row; a photo without a stored hash has no score. */
    private fun memberEntry(
        item: MediaItem,
        relPath: String,
        score: Int?,
        addedAt: Long,
    ): SimilarityStore.MemberEntry = SimilarityStore.MemberEntry(
        uri = item.uri.toString(),
        path = item.canonicalPath().orEmpty(),
        relPath = relPath,
        score = score,
        addedAt = addedAt,
    )

    /**
     * Share of matching bits between [uri]'s active-algorithm hash and the group's
     * best copy, 0..100. Null when either side was never indexed: an unscored
     * member is honest, a fabricated 0 would not be.
     */
    private fun similarityScore(
        signatures: Map<String, SimilarityStore.Signature>,
        uri: String,
        bestHash: Long?,
        algorithm: SimilarityAlgorithm,
    ): Int? {
        val hash = signatures[uri]?.hashFor(algorithm) ?: return null
        val reference = bestHash ?: return null
        val matching = PerceptualHash.BITS - PerceptualHash.hamming(hash, reference)
        return (matching * 100) / PerceptualHash.BITS
    }

    /** Snapshot envelope shared by the initial write and every re-render. */
    private fun groupSnapshot(
        settings: AppSettings,
        created: String,
        updated: String,
        best: String?,
        files: List<GroupFileEntry>,
    ): GroupSnapshot = GroupSnapshot(
        format = GroupJsonc.FormatVersion,
        created = created,
        updated = updated,
        algorithm = settings.similarityAlgorithm.name.lowercase(),
        threshold = settings.similaritySensitivity.maxDistance,
        best = best,
        files = files,
    )

    /** Member with the best stored quality — the recompute path of "best". */
    private fun bestMemberName(
        members: List<SimilarityStore.GroupMemberRow>,
        signatures: Map<String, SimilarityStore.Signature>,
    ): String? = members.sortedWith(
        compareByDescending<SimilarityStore.GroupMemberRow> { row ->
            signatures[row.uri]?.let {
                PerceptualHash.qualityScore(it.width, it.height, it.bytes, it.sharpness)
            } ?: 0.0
        }.thenBy { it.relPath },
    ).firstOrNull()?.relPath

    /** Registry timestamps are epoch millis; the files carry ISO-8601. */
    private fun epochIso(millis: Long): String =
        Instant.ofEpochMilli(millis)
            .atZone(ZoneId.systemDefault())
            .withNano(0)
            .format(IsoTimestamp)

    /**
     * Records a user verdict: the DB exclusion row (the primary record the
     * candidate pass reads) plus the tree ledger entries that survive a
     * reinstall. Only `not_similar` and `kept` belong in the ledger — a grouped
     * photo needs no entry because its marker already survives.
     */
    suspend fun recordRejections(
        context: Context,
        items: List<MediaItem>,
        reason: SimilarityStore.ExclusionReason,
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        SimilarityStore.exclude(context, items, reason)
        if (reason != SimilarityStore.ExclusionReason.NOT_SIMILAR &&
            reason != SimilarityStore.ExclusionReason.KEPT
        ) {
            return@withContext
        }

        val signatures = SimilarityStore.signatures(context)
        val rejectedAt = GroupTimestamps.now()
        val trees = runCatching { ledgerTrees() }.getOrDefault(emptyList())
        for (tree in trees) {
            val rel = treeUriToRelativePath(context, tree.toString())?.trim('/').orEmpty()
            val covered = items.filter { item ->
                val dir = item.canonicalDirPath()?.trim('/') ?: return@filter false
                rel.isBlank() || dir.equals(rel, ignoreCase = true) ||
                    dir.startsWith("$rel/", ignoreCase = true)
            }
            if (covered.isEmpty()) continue

            // The DB row above already landed; a ledger failure degrades
            // persistence, never the verdict itself.
            runCatching {
                val root = GroupFileIO.treeRootDocId(tree) ?: return@runCatching
                val existingDoc = GroupFileIO.childDocId(
                    context,
                    tree,
                    root,
                    GroupFileIO.LedgerFileName,
                )
                val existing = existingDoc
                    ?.let { GroupFileIO.readText(context, tree, it) }
                    ?.let { GroupJsonc.parseRejectionLedger(it) }
                    ?.rejections.orEmpty()

                val additions = covered.mapNotNull { item ->
                    val path = rejectionRelativePath(item, rel) ?: return@mapNotNull null
                    val signature = signatures[item.uri.toString()]
                    RejectionEntry(
                        path = path,
                        phash = signature?.let { SimilarityStore.phashHex(it.hashPhash) },
                        bytes = item.sizeBytes,
                        reason = reason.stored,
                        rejected = rejectedAt,
                    )
                }
                if (additions.isEmpty()) return@runCatching

                // Repeated verdicts on the same file replace their old row
                // instead of piling up.
                val merged = existing.filterNot { old ->
                    additions.any { it.sameRejectionIdentity(old) }
                } + additions
                GroupFileIO.writeText(
                    context,
                    tree,
                    root,
                    GroupFileIO.LedgerFileName,
                    GroupJsonc.renderRejectionLedger(
                        RejectionLedger(GroupJsonc.FormatVersion, merged),
                    ),
                )
            }.onFailure { e ->
                AppLog.w("similarity: writing the rejection ledger under $tree failed", e)
            }
        }
    }

    /**
     * Removes every ledger entry on every granted tree. The clear action wiped
     * the DB, so the ledger must go too or each cleared verdict would come back
     * at the next restore. Never throws.
     */
    suspend fun clearRejectionLedgers(context: Context) = withContext(Dispatchers.IO) {
        val trees = runCatching { ledgerTrees() }.getOrDefault(emptyList())
        for (tree in trees) {
            runCatching {
                val root = GroupFileIO.treeRootDocId(tree) ?: return@runCatching
                val docId = GroupFileIO.childDocId(
                    context,
                    tree,
                    root,
                    GroupFileIO.LedgerFileName,
                ) ?: return@runCatching
                val ledger = GroupFileIO.readText(context, tree, docId)
                    ?.let { GroupJsonc.parseRejectionLedger(it) }
                if (ledger == null) {
                    // Unreadable/unparseable: leave the file alone rather than
                    // destroy a record this version cannot interpret.
                    AppLog.w(
                        "similarity: couldn't parse ${GroupFileIO.LedgerFileName} under $tree",
                    )
                    return@runCatching
                }
                if (GroupFileIO.delete(context, tree, docId)) {
                    AppLog.d(
                        "similarity: cleared ${ledger.rejections.size} ledger row(s) under $tree",
                    )
                } else {
                    // Deleting failed: an empty ledger still prevents the
                    // cleared verdicts from resurrecting.
                    GroupFileIO.writeText(
                        context,
                        tree,
                        root,
                        GroupFileIO.LedgerFileName,
                        GroupJsonc.renderRejectionLedger(
                            RejectionLedger(GroupJsonc.FormatVersion, emptyList()),
                        ),
                    )
                }
            }.onFailure { e ->
                AppLog.w("similarity: clearing the rejection ledger under $tree failed", e)
            }
        }
    }

    /**
     * Granted trees that can carry a ledger — the persisted group grants plus
     * the user's browsing grants, de-duplicated by URI.
     */
    private fun ledgerTrees(): List<Uri> {
        val seen = HashSet<String>()
        return (SettingsRepository.groupTreeUris() +
            SettingsRepository.settings.value.selectedTreeUris)
            .mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
            .filter { seen.add(it.toString()) }
    }

    /** Ledger paths are relative to the tree root; the canonical path is not. */
    private fun rejectionRelativePath(item: MediaItem, treeRel: String): String? {
        val path = item.canonicalPath() ?: return null
        if (treeRel.isBlank()) return path.trimStart('/')
        return if (path.startsWith(treeRel, ignoreCase = true)) {
            path.substring(treeRel.length).trimStart('/')
        } else {
            path.trimStart('/')
        }
    }

    /** Stable identity of a ledger row for de-duplication. */
    private fun RejectionEntry.sameRejectionIdentity(other: RejectionEntry): Boolean =
        path == other.path && phash == other.phash && bytes == other.bytes

    /** Escapes SQL LIKE wildcards so a path's own `%`/`_` characters can't broaden the match. */
    private fun escapeLikePath(value: String): String =
        value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /**
     * Deletes the source of a move. SAF items delete through the document
     * provider; MediaStore items try a direct contentResolver delete (works for
     * app-owned files; others need the system consent flow).
     */
    private fun deleteSource(context: Context, item: MediaItem): Boolean = try {
        deleteOriginal(context, item)
    } catch (e: Exception) {
        AppLog.w("couldn't remove move source ${item.uri}", e)
        false
    }

    /**
     * Deletes [item]'s original: through the document provider for SAF documents
     * (needs write grant), else through MediaStore.
     *
     * MediaStore deletes go through the type-specific collection (Images/Video),
     * never the generic `Files` URI: deleting from `Files` can drop only the
     * index row and leave the bytes on disk, after which the media scanner
     * re-adds them and the file reappears in the gallery.
     */
    private fun deleteOriginal(context: Context, item: MediaItem): Boolean =
        if (DocumentsContract.isDocumentUri(context, item.uri)) {
            DocumentsContract.deleteDocument(context.contentResolver, item.uri)
        } else {
            val uri = if (item.id != 0L) mediaCollectionUri(item.isVideo, item.id) else item.uri
            context.contentResolver.delete(uri, null, null) > 0
        }

    /**
     * Post-delete self-check: true when [item]'s original is really gone from the
     * provider. Guards against providers that report success without removing the
     * row, which would otherwise resurface the file after a media scan.
     */
    private fun originalGone(context: Context, item: MediaItem): Boolean =
        if (DocumentsContract.isDocumentUri(context, item.uri)) {
            !documentExists(context, item.uri)
        } else if (item.id != 0L) {
            !mediaRowExists(context, item.id, item.isVideo)
        } else {
            true
        }

    private fun documentExists(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.query(
            uri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null,
            null,
            null,
        )?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) {
        false
    }

    private fun mediaRowExists(context: Context, id: Long, isVideo: Boolean): Boolean = try {
        context.contentResolver.query(
            mediaCollectionUri(isVideo, id),
            arrayOf(MediaStore.MediaColumns._ID),
            null,
            null,
            null,
        )?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) {
        false
    }

    /** Resolves a picked tree URI to its root document URI, or null on failure. */
    private fun rootDocumentOf(context: Context, treeUri: Uri): Uri? = try {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    } catch (_: Exception) {
        null
    }

    /** Creates a document for [item] under [destDir] and streams the bytes in. */
    private fun createAndCopy(context: Context, item: MediaItem, destDir: Uri): Boolean {
        val baseName = item.displayName
            ?: item.uri.lastPathSegment
            ?: "file_${System.currentTimeMillis()}"
        val mime = item.mimeType ?: "application/octet-stream"

        // If a document with the same name already exists, append a numeric
        // suffix so copies/moves never silently overwrite a file.
        val dst = createUniqueDocument(baseName) { candidate ->
            DocumentsContract.createDocument(
                context.contentResolver,
                destDir,
                mime,
                candidate,
            )
        } ?: return false

        context.contentResolver.openInputStream(item.uri)?.use { input ->
            context.contentResolver.openOutputStream(dst, "w")?.use { output ->
                input.copyTo(output)
                return true
            }
        }
        return false
    }

    /** Queries MediaStore image/video rows, optionally restricted to a bucket. */
    private fun queryMedia(context: Context, bucketId: String? = null): List<MediaItem> =
        queryMediaInternal(
            context,
            selection = if (bucketId != null) {
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND " +
                    "${MediaStore.Files.FileColumns.BUCKET_ID} = ?"
            } else {
                "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
            },
            selectionArgs = mutableListOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
            ).apply {
                if (bucketId != null) add(bucketId)
            }.toTypedArray(),
        )

    /** Queries MediaStore image/video rows that live exactly in [dirPath]. */
    private fun queryMediaByPath(context: Context, dirPath: String): List<MediaItem> =
        queryMediaInternal(
            context,
            selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND " +
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} = ?",
            selectionArgs = arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                dirPath.trimEnd('/') + "/",
            ),
        )

    private fun queryMediaInternal(
        context: Context,
        selection: String,
        selectionArgs: Array<String>,
    ): List<MediaItem> {
        val collection = MediaStore.Files.getContentUri("external")
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
        // Items another app moved to the system trash stay hidden.
        val effectiveSelection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "($selection) AND (${MediaStore.MediaColumns.IS_TRASHED} = 0)"
        } else {
            selection
        }

        val items = mutableListOf<MediaItem>()
        context.contentResolver.query(
            collection,
            MediaProjection,
            effectiveSelection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
            val bucketNameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
            val pathCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val modifiedCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val mediaType = cursor.getInt(typeCol)
                items.add(
                    MediaItem(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        bucketId = cursor.getString(bucketIdCol) ?: "",
                        bucketName = cursor.getString(bucketNameCol) ?: "Unknown",
                        relativePath = cursor.getString(pathCol),
                        dateAdded = cursor.getLong(dateCol),
                        dateTaken = cursor.getLong(takenCol),
                        isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                        displayName = cursor.getString(nameCol),
                        mimeType = cursor.getString(mimeCol),
                        // DATE_MODIFIED is epoch seconds, matching DATE_ADDED.
                        lastModified = cursor.getLong(modifiedCol),
                        sizeBytes = cursor.getLong(sizeCol),
                    ),
                )
            }
        }
        return items
    }
}

/**
 * True when this item was deleted in this session. Matched by URI, or by
 * canonical path so a lingering MediaStore twin of a SAF-deleted file (same
 * physical file, different URI) is hidden too.
 */
internal fun MediaItem.isExcluded(uris: Set<Uri>, paths: Set<String>): Boolean =
    uri in uris || (canonicalPath()?.let { it in paths } == true)

/**
 * Throttles a per-item progress callback so a batch move/copy emits on a steady
 * cadence instead of once per file.
 *
 * The grouping UI feeds every progress value straight into Compose snapshot
 * state, so an emission per moved file turns a large batch into a recomposition
 * storm (and a churny progress bar). This gate forwards at most one value per
 * [minIntervalMs], but the final value always passes through — the caller's bar
 * can therefore never stall one short of completion, even when the last item
 * lands inside the throttle window.
 *
 * Deliberately not thread-safe: every caller runs its loop on a single IO
 * coroutine, so a plain Long timestamp is enough and there is no lock to pay
 * for on the hot path.
 */
private class ProgressThrottle(
    private val minIntervalMs: Long = 80L,
    private val emit: (Int) -> Unit,
) {
    private var lastEmitAt = 0L

    fun report(value: Int, isFinal: Boolean) {
        val now = System.currentTimeMillis()
        if (isFinal || now - lastEmitAt >= minIntervalMs) {
            lastEmitAt = now
            emit(value)
        }
    }
}
