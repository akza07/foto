package fool.akza.foto.data.similarity

import android.content.ContentValues
import android.content.Context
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
 * Conventions (shared with [fool.akza.foto.data.MetadataStore]): WAL so the UI
 * can read while a pass writes, `synchronous = NORMAL` because every row is
 * derived from a file that can be read again, and a schema change drops and
 * rebuilds rather than migrating.
 */
object SimilarityStore {

    private const val DB_NAME = "similarity.db"
    private const val DB_VERSION = 1

    private const val SIGNATURE = "similarity_signature"
    private const val EXCLUDED = "similarity_excluded"

    /** Why a photo will not be offered as a similar candidate again. */
    enum class ExclusionReason(val stored: String) {
        /** The user said the group was not actually similar. */
        NOT_SIMILAR("not_similar"),

        /** The group was renamed to the predefined duplicate name. */
        RENAMED("renamed"),

        /** The group was moved into its "<prefix>-N" folder; the prefix filter keeps it out of similar photos. */
        GROUPED("grouped"),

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

    @Volatile private var helper: Helper? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _version = MutableStateFlow(0)

    /** Bumped whenever stored signatures or exclusions change. */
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
    suspend fun stamps(context: Context): Map<String, String> = withContext(Dispatchers.IO) {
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
        withContext(Dispatchers.IO) {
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

    suspend fun upsertAll(context: Context, entries: List<Entry>) = withContext(Dispatchers.IO) {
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

    /** Drops signatures for photos that are gone. Chunked for the SQLite limit. */
    suspend fun prune(context: Context, keep: Collection<String>) = withContext(Dispatchers.IO) {
        runCatching {
            val db = helper(context).writableDatabase
            val known = stamps(context).keys
            val stale = known.filterNot { it in keep }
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

    /** Wipes signatures and exclusions. Callers follow with a reload. */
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

    suspend fun exclusions(context: Context): Exclusions = withContext(Dispatchers.IO) {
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
     * resurface on the next build.
     */
    suspend fun exclude(
        context: Context,
        items: List<MediaItem>,
        reason: ExclusionReason,
    ) = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext
        runCatching {
            val db = helper(context).writableDatabase
            val excludedAt = System.currentTimeMillis()
            db.beginTransaction()
            try {
                val values = ContentValues()
                for (item in items) {
                    values.clear()
                    values.put("uri", item.uri.toString())
                    values.put("path", item.canonicalPath())
                    values.put("reason", reason.stored)
                    values.put("excluded_at", excludedAt)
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

    // -----------------------------------------------------------------------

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
                    excluded_at INTEGER NOT NULL
                ) WITHOUT ROWID
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_similarity_excluded_path ON $EXCLUDED(path)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Both tables are derived from files we can re-read, so rebuilding
            // is correct and cheaper than writing a migration.
            db.execSQL("DROP TABLE IF EXISTS $SIGNATURE")
            db.execSQL("DROP TABLE IF EXISTS $EXCLUDED")
            onCreate(db)
        }
    }
}
