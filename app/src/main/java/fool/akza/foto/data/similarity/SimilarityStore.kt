package fool.akza.foto.data.similarity

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import fool.akza.foto.AppLog
import fool.akza.foto.data.MediaItem
import fool.akza.foto.data.canonicalPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * On-disk home of the similarity index: one perceptual signature per photo, and
 * the set of photos the user has decided they are done with.
 *
 * Why SQLite and not a flat file like [fool.akza.foto.data.GallerySnapshot]: the
 * signature table is one row per photo in the library (tens of thousands), it is
 * written incrementally while the app is being used, and single photos are
 * updated and pruned constantly. That is a database. The excluded set, on the
 * other hand, is a handful of rows that has to survive a rename, so it lives
 * here too rather than in SharedPreferences.
 *
 * All four hashes are stored per row even though only one algorithm is being
 * shown: they cost 32 bytes and come out of the same decode, so switching the
 * algorithm re-groups instantly instead of re-reading every photo in the
 * library. What a switch recalculates is the grouping — the actual index.
 *
 * Everything lives in the app's private database: signatures, plus exclusions
 * carrying both the URI and the canonical path (and the pHash/bytes identity) so
 * a renamed or moved photo stays excluded. No sidecar files are written into the
 * user's folders, and nothing is shared with other apps.
 *
 * Conventions (shared with [fool.akza.foto.data.MetadataStore]): WAL so the UI
 * can read while a pass writes and `synchronous = NORMAL` because every row is
 * derived from a file that can be read again.
 */
object SimilarityStore {

    private const val DB_NAME = "similarity.db"
    private const val DB_VERSION = 3

    private const val SIGNATURE = "similarity_signature"
    private const val EXCLUDED = "similarity_excluded"

    /** Why a photo will not be offered as a similar candidate again. */
    enum class ExclusionReason(val stored: String) {
        /** The user said the group was not actually similar. */
        NOT_SIMILAR("not_similar"),

        /** Duplicates were deleted and this is the copy that was kept. */
        KEPT("kept"),
    }

    /** One photo's stored signature, with all four algorithm hashes. */
    data class Signature(
        val hashPhash: Long,
        val hashDhash: Long,
        val hashAhash: Long,
        val hashWhash: Long,
        val width: Int,
        val height: Int,
        val sharpness: Double,
        val bytes: Long,
        val stamp: String,
    ) {
        fun hashFor(algorithm: SimilarityAlgorithm): Long = when (algorithm) {
            SimilarityAlgorithm.PHASH -> hashPhash
            SimilarityAlgorithm.DHASH -> hashDhash
            SimilarityAlgorithm.AHASH -> hashAhash
            SimilarityAlgorithm.WHASH -> hashWhash
        }
    }

    /** Rows the user has opted out of similarity matching. */
    data class Exclusions(
        val uris: Set<String> = emptySet(),
        val paths: Set<String> = emptySet(),
    ) {
        val isEmpty: Boolean get() = uris.isEmpty() && paths.isEmpty()

        /**
         * A photo is excluded when its URI *or* its canonical path is known.
         *
         * Both are needed: renaming through MediaStore keeps the URI but changes
         * the path, while renaming a SAF document changes the URI, so either
         * one alone would let a renamed group resurface.
         */
        fun contains(uri: String, path: String?): Boolean =
            uri in uris || (path != null && path in paths)
    }

    /**
     * A photo's move/rename-surviving identity: perceptual hash and byte size.
     *
     * Both halves are needed. Paths change on a rename and URIs change on a
     * reinstall, while a re-encoded copy keeps neither hash nor size — but two
     * unrelated files of the same size are common, so a half identity never
     * matches on its own.
     */
    data class StableIdentity(
        /** Lowercase 16-digit hex of the perceptual hash, or null when unindexed. */
        val phash: String?,
        /** File size in bytes, or null when unknown. */
        val bytes: Long?,
    )

    /**
     * Stable hex rendering of a perceptual hash, as written to the marker and
     * ledger files (lowercase, zero-padded to 16 digits).
     *
     * Kept here next to the column it serializes so every writer agrees on the
     * spelling; the ledger matches on the string, not on the number.
     */
    fun phashHex(hash: Long): String = java.lang.Long.toHexString(hash).padStart(16, '0')

    @Volatile private var helper: Helper? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _version = MutableStateFlow(0)

    /** Bumped whenever stored signatures, exclusions, groups or marker rows change. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun helper(context: Context): Helper {
        helper?.let { return it }
        synchronized(this) {
            helper?.let { return it }
            return Helper(context.applicationContext).also { helper = it }
        }
    }

    // -----------------------------------------------------------------------
    // Signatures

    /** Stored stamp per URI, so a pass only re-reads files that changed. */
    suspend fun stamps(context: Context): Map<String, String> =
        withContext(fool.akza.foto.data.BackgroundWork.dispatcher) {
        runCatching {
            val result = HashMap<String, String>()
            helper(context).readableDatabase.rawQuery(
                "SELECT uri, stamp FROM $SIGNATURE",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) result[cursor.getString(0)] = cursor.getString(1)
            }
            result
        }.onFailure { AppLog.w("similarity: reading stamps failed", it) }
            .getOrDefault(emptyMap())
    }

    /** Every stored signature, keyed by photo URI. */
    suspend fun signatures(context: Context): Map<String, Signature> =
        withContext(fool.akza.foto.data.BackgroundWork.dispatcher) {
            runCatching {
                val result = HashMap<String, Signature>()
                helper(context).readableDatabase.rawQuery(
                    """
                    SELECT uri, hash_phash, hash_dhash, hash_ahash, hash_whash,
                           width, height, sharpness, bytes, stamp
                    FROM $SIGNATURE
                    """.trimIndent(),
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        result[cursor.getString(0)] = Signature(
                            hashPhash = cursor.getLong(1),
                            hashDhash = cursor.getLong(2),
                            hashAhash = cursor.getLong(3),
                            hashWhash = cursor.getLong(4),
                            width = cursor.getInt(5),
                            height = cursor.getInt(6),
                            sharpness = cursor.getDouble(7),
                            bytes = cursor.getLong(8),
                            stamp = cursor.getString(9),
                        )
                    }
                }
                result
            }.onFailure { AppLog.w("similarity: reading signatures failed", it) }
                .getOrDefault(emptyMap())
        }

    /** A signature plus the URI it belongs to, ready to be written. */
    data class Entry(val uri: String, val signature: Signature)

    suspend fun upsertAll(context: Context, entries: List<Entry>) =
        withContext(fool.akza.foto.data.BackgroundWork.dispatcher) {
        if (entries.isEmpty()) return@withContext
        runCatching {
            val db = helper(context).writableDatabase
            val indexedAt = System.currentTimeMillis()
            db.beginTransaction()
            try {
                val values = ContentValues()
                for (entry in entries) {
                    val signature = entry.signature
                    values.clear()
                    values.put("uri", entry.uri)
                    values.put("hash_phash", signature.hashPhash)
                    values.put("hash_dhash", signature.hashDhash)
                    values.put("hash_ahash", signature.hashAhash)
                    values.put("hash_whash", signature.hashWhash)
                    values.put("width", signature.width)
                    values.put("height", signature.height)
                    values.put("sharpness", signature.sharpness)
                    values.put("bytes", signature.bytes)
                    values.put("stamp", signature.stamp)
                    values.put("indexed_at", indexedAt)
                    db.insertWithOnConflict(
                        SIGNATURE,
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // Deliberately no version bump: a pass commits many batches, and each
            // bump would restart the caller's effect and cancel the very pass
            // that produced it. The indexer publishes [SimilarityIndexer.generation]
            // once when the pass ends, which is the signal observers need.
        }.onFailure { AppLog.w("similarity: storing ${entries.size} signatures failed", it) }
    }

    /**
     * Drops signatures for photos that are gone. Chunked for the SQLite limit.
     * [knownUris] lets a pass reuse the stamps it already read instead of doing
     * a second full table scan; [known] stays a set lookup rather than O(n²)
     * list containment.
     */
    suspend fun prune(
        context: Context,
        keep: Collection<String>,
        knownUris: Set<String>? = null,
    ) = withContext(fool.akza.foto.data.BackgroundWork.dispatcher) {
        runCatching {
            val db = helper(context).writableDatabase
            val known = knownUris ?: stamps(context).keys
            val keepSet = if (keep is Set) keep else keep.toSet()
            val stale = known.filterNot { it in keepSet }
            if (stale.isEmpty()) return@withContext
            db.beginTransaction()
            try {
                stale.chunked(400).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.execSQL(
                        "DELETE FROM $SIGNATURE WHERE uri IN ($placeholders)",
                        chunk.toTypedArray(),
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            _version.value += 1
        }.onFailure { AppLog.w("similarity: prune failed", it) }
    }

    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        runCatching {
            helper(context).readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM $SIGNATURE",
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }.getOrDefault(0)
    }

    /**
     * Wipes signatures and exclusions. Callers follow with a reload; the next
     * background pass re-fingerprints the library.
     */
    fun invalidate(context: Context) {
        scope.launch {
            runCatching {
                val db = helper(context).writableDatabase
                db.execSQL("DELETE FROM $SIGNATURE")
                db.execSQL("DELETE FROM $EXCLUDED")
                _version.value += 1
            }.onFailure { AppLog.w("similarity: invalidate failed", it) }
        }
    }

    // -----------------------------------------------------------------------
    // Exclusions

    suspend fun exclusions(context: Context): Exclusions =
        withContext(fool.akza.foto.data.BackgroundWork.dispatcher) {
        runCatching {
            val uris = HashSet<String>()
            val paths = HashSet<String>()
            helper(context).readableDatabase.rawQuery(
                "SELECT uri, path FROM $EXCLUDED",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    uris += cursor.getString(0)
                    cursor.getString(1)?.let(paths::add)
                }
            }
            Exclusions(uris = uris, paths = paths)
        }.onFailure { AppLog.w("similarity: reading exclusions failed", it) }
            .getOrDefault(Exclusions())
    }

    /**
     * Records [items] as done with. Both identity forms are written so a later
     * rename — of either kind — cannot resurrect the group.
     *
     * A MediaStore rename keeps the URI but changes the path, and a SAF rename
     * changes the URI, so storing only one of the two would let a renamed group
     * resurface on the next build. The perceptual hash and byte size are stored
     * alongside them because that pair is the only identity that survives an
     * app reinstall, when both URIs and paths may be gone.
     *
     * [identities] overrides the identity looked up in the signature table; an
     * item without a stored signature still contributes its [MediaItem.sizeBytes]
     * as the size half.
     */
    suspend fun exclude(
        context: Context,
        items: List<MediaItem>,
        reason: ExclusionReason,
        identities: Map<String, StableIdentity> = emptyMap(),
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        runCatching {
            val db = helper(context).writableDatabase
            val stored = identitiesFor(db, items.map { it.uri.toString() })
            val excludedAt = System.currentTimeMillis()
            db.beginTransaction()
            try {
                val values = ContentValues()
                for (item in items) {
                    val uri = item.uri.toString()
                    values.clear()
                    values.put("uri", uri)
                    values.put("path", item.canonicalPath())
                    values.put("reason", reason.stored)
                    values.put("excluded_at", excludedAt)
                    values.put(
                        "phash",
                        identities[uri]?.phash ?: stored[uri]?.phash,
                    )
                    values.put(
                        "bytes",
                        identities[uri]?.bytes
                            ?: stored[uri]?.bytes
                            ?: item.sizeBytes.takeIf { it > 0 },
                    )
                    db.insertWithOnConflict(
                        EXCLUDED,
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            _version.value += 1
        }.onFailure { AppLog.w("similarity: excluding ${items.size} item(s) failed", it) }
    }

    /**
     * Whether an exclusion already covers this photo — the restore path after a
     * reinstall, when URIs are new and paths may have moved.
     *
     * A row matches when its stored path equals [path], or when both [phash] and
     * [bytes] equal the stored identity pair. Path is the primary key (it is what
     * the ledger lists); the identity pair is the fallback for a moved file. An
     * incomplete identity never matches, so unrelated files cannot suppress each
     * other.
     */
    suspend fun exclusionMatches(
        context: Context,
        path: String? = null,
        phash: String? = null,
        bytes: Long? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val clauses = ArrayList<String>(2)
        val args = ArrayList<String>(3)
        if (!path.isNullOrBlank()) {
            clauses += "path = ?"
            args += path
        }
        if (!phash.isNullOrBlank() && bytes != null) {
            clauses += "(phash = ? AND bytes = ?)"
            args += phash
            args += bytes.toString()
        }
        if (clauses.isEmpty()) return@withContext false
        runCatching {
            helper(context).readableDatabase.rawQuery(
                "SELECT 1 FROM $EXCLUDED WHERE ${clauses.joinToString(" OR ")} LIMIT 1",
                args.toTypedArray(),
            ).use { cursor -> cursor.moveToFirst() }
        }.onFailure { AppLog.w("similarity: matching an exclusion failed", it) }
            .getOrDefault(false)
    }

    /**
     * The stable identities stored for [uris], keyed by URI.
     *
     * Read per exclusion write (never for the whole table) because only the
     * photos being excluded matter; missing rows simply mean "no hash yet".
     */
    private fun identitiesFor(
        db: SQLiteDatabase,
        uris: Collection<String>,
    ): Map<String, StableIdentity> {
        if (uris.isEmpty()) return emptyMap()
        val result = HashMap<String, StableIdentity>(uris.size)
        // 400 URIs per statement stays under the 999-variable limit older
        // Android SQLite builds enforce.
        uris.chunked(400).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT uri, hash_phash, bytes FROM $SIGNATURE WHERE uri IN ($placeholders)",
                chunk.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result[cursor.getString(0)] = StableIdentity(
                        phash = phashHex(cursor.getLong(1)),
                        bytes = cursor.getLong(2).takeIf { it > 0 },
                    )
                }
            }
        }
        return result
    }

    suspend fun excludedCount(context: Context): Int = withContext(Dispatchers.IO) {
        runCatching {
            helper(context).readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM $EXCLUDED",
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }.getOrDefault(0)
    }

    /** Restores every excluded photo as a candidate again. */
    suspend fun clearExclusions(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            helper(context).writableDatabase.execSQL("DELETE FROM $EXCLUDED")
            _version.value += 1
        }.onFailure { AppLog.w("similarity: clearing exclusions failed", it) }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

        init {
            // A grouping pass reads this table on the UI's behalf while the
            // indexer writes rows behind it; WAL lets the reader see the last
            // commit instead of waiting for the writer.
            setWriteAheadLoggingEnabled(true)
        }

        override fun onConfigure(db: SQLiteDatabase) {
            // Everything here is derived from files that can be read again, so
            // losing the last commits to a crash is acceptable and a corrupt
            // database is not. That is exactly NORMAL under WAL.
            db.execSQL("PRAGMA synchronous = NORMAL")
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE $SIGNATURE (
                    uri TEXT PRIMARY KEY NOT NULL,
                    hash_phash INTEGER NOT NULL,
                    hash_dhash INTEGER NOT NULL,
                    hash_ahash INTEGER NOT NULL,
                    hash_whash INTEGER NOT NULL,
                    width INTEGER NOT NULL,
                    height INTEGER NOT NULL,
                    sharpness REAL NOT NULL,
                    bytes INTEGER NOT NULL,
                    stamp TEXT NOT NULL,
                    indexed_at INTEGER NOT NULL
                ) WITHOUT ROWID
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE $EXCLUDED (
                    uri TEXT PRIMARY KEY NOT NULL,
                    path TEXT,
                    reason TEXT NOT NULL,
                    excluded_at INTEGER NOT NULL,
                    phash TEXT,
                    bytes INTEGER
                ) WITHOUT ROWID
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_similarity_excluded_path ON $EXCLUDED(path)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("DROP TABLE IF EXISTS $SIGNATURE")
                db.execSQL("DROP TABLE IF EXISTS $EXCLUDED")
                onCreate(db)
                return
            }
            if (oldVersion < 3) {
                // Revision: the folder-grouping feature and its marker cache were
                // removed; keep signatures and exclusions, drop the dead tables.
                db.execSQL("DROP TABLE IF EXISTS similarity_group_member")
                db.execSQL("DROP TABLE IF EXISTS similarity_group")
                db.execSQL("DROP TABLE IF EXISTS marker_cache")
            }
        }
    }
}
