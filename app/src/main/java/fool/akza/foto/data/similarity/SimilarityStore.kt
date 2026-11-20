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
 * Grouping is file-backed now (`.foto_grouping.jsonc` in the group directory,
 * `.foto_rejections.jsonc` at each granted tree root), so this database is a
 * *cache*, never the source of truth. Three additions support that model: the
 * group registry and its members mirror what the markers say, the marker cache
 * answers "does this directory have a marker" without touching SAF in the
 * candidate hot path, and exclusions carry a stable (path, phash, bytes)
 * identity so a ledger replay after reinstall can suppress the same photos
 * again.
 *
 * Conventions (shared with [fool.akza.foto.data.MetadataStore]): WAL so the UI
 * can read while a pass writes, `synchronous = NORMAL` because every row is
 * derived from a file that can be read again, and a schema change drops and
 * rebuilds rather than migrating.
 */
object SimilarityStore {

    private const val DB_NAME = "similarity.db"
    private const val DB_VERSION = 2

    private const val SIGNATURE = "similarity_signature"
    private const val EXCLUDED = "similarity_excluded"
    private const val GROUP = "similarity_group"
    private const val GROUP_MEMBER = "similarity_group_member"
    private const val MARKER_CACHE = "marker_cache"

    /** `.foto_grouping.jsonc` format Foto writes and understands in full. */
    const val GROUP_FORMAT_VERSION = 1

    /** Why a photo will not be offered as a similar candidate again. */
    enum class ExclusionReason(val stored: String) {
        /** The user said the group was not actually similar. */
        NOT_SIMILAR("not_similar"),

        /** The group was renamed to the predefined duplicate name. */
        RENAMED("renamed"),

        /**
         * The group was moved into its "<prefix>-N" folder.
         *
         * A cache convenience only: the source of truth is the
         * `.foto_grouping.jsonc` marker in that directory. Grouped photos stay in
         * the signature table (so newly found copies can still match them) and
         * are filtered at snapshot time through the marker cache.
         */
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

    /**
     * Wipes signatures and exclusions. Callers follow with a reload.
     *
     * Groups and the marker cache are deliberately kept: they mirror the
     * filesystem (markers and ledgers), not the signatures being rebuilt, and the
     * sync pass is what reconciles them.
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

    // -----------------------------------------------------------------------
    // Groups

    /**
     * One directory registered as a similarity group.
     *
     * [markerWritten] false means the group exists only in this cache because no
     * SAF tree grant covered its directory (the index-only fallback); it is not
     * portable and the ledger has no entry for it. [formatVersion] is the
     * `.foto_grouping.jsonc` format last written or adopted — higher-than-known
     * formats are adopted by existence and kept as reported.
     */
    data class GroupRow(
        val groupId: Long,
        /** Directory of the group, in the canonical column form of `canonicalDirPath`. */
        val dirPath: String,
        val createdAt: Long,
        val markerWritten: Boolean,
        val formatVersion: Int,
    )

    /** One photo registered as a member of a group. */
    data class GroupMemberRow(
        val uri: String,
        val path: String,
        val groupId: Long,
        /** Path relative to the group directory, exactly as the snapshot lists it. */
        val relPath: String,
        /** Similarity vs the group's best copy, 0..100; null when not scored. */
        val score: Int?,
        val addedAt: Long,
    )

    /** A member to write for a known group; [addedAt] defaults to now. */
    data class MemberEntry(
        val uri: String,
        val path: String,
        val relPath: String,
        val score: Int? = null,
        val addedAt: Long = System.currentTimeMillis(),
    )

    /**
     * Registers [dirPath] as a group and returns its stable `group_id`.
     *
     * The row is updated in place, never replaced: member rows point at the id, so
     * a repeated registration (a marker rewrite, a sync pass) must return the same
     * identity. `created_at` is refreshed on every write — it records when the
     * current registration was confirmed, and the marker file is the truth, not
     * this row. Returns null when the write failed.
     */
    suspend fun upsertGroup(
        context: Context,
        dirPath: String,
        markerWritten: Boolean,
        formatVersion: Int = GROUP_FORMAT_VERSION,
    ): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val db = helper(context).writableDatabase
            val now = System.currentTimeMillis()
            val marker = if (markerWritten) 1 else 0
            db.beginTransaction()
            try {
                db.execSQL(
                    "INSERT OR IGNORE INTO $GROUP " +
                        "(dir_path, created_at, marker_written, format_version) VALUES (?, ?, ?, ?)",
                    arrayOf<Any?>(dirPath, now, marker, formatVersion),
                )
                db.execSQL(
                    "UPDATE $GROUP SET created_at = ?, marker_written = ?, format_version = ? " +
                        "WHERE dir_path = ?",
                    arrayOf<Any?>(now, marker, formatVersion, dirPath),
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val id = groupIdFor(db, dirPath)
            _version.value += 1
            id
        }.onFailure { AppLog.w("similarity: registering group '$dirPath' failed", it) }
            .getOrNull()
    }

    /** The registry row for [dirPath], or null when the directory is not a group. */
    suspend fun group(context: Context, dirPath: String): GroupRow? = withContext(Dispatchers.IO) {
        runCatching {
            helper(context).readableDatabase.rawQuery(
                "SELECT group_id, dir_path, created_at, marker_written, format_version " +
                    "FROM $GROUP WHERE dir_path = ?",
                arrayOf(dirPath),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.toGroupRow() else null }
        }.onFailure { AppLog.w("similarity: reading group '$dirPath' failed", it) }.getOrNull()
    }

    /** Every registered group, in registration order. */
    suspend fun groups(context: Context): List<GroupRow> = withContext(Dispatchers.IO) {
        runCatching {
            val result = ArrayList<GroupRow>()
            helper(context).readableDatabase.rawQuery(
                "SELECT group_id, dir_path, created_at, marker_written, format_version " +
                    "FROM $GROUP ORDER BY created_at, group_id",
                null,
            ).use { cursor -> while (cursor.moveToNext()) result += cursor.toGroupRow() }
            result
        }.onFailure { AppLog.w("similarity: reading groups failed", it) }
            .getOrDefault(emptyList())
    }

    /**
     * Removes the group registered for [dirPath] and every member row it owns.
     *
     * Members are deleted explicitly because foreign keys are not enforced in
     * this database. Losing the row is harmless: the marker file is the source of
     * truth and the next sync re-adopts the directory.
     */
    suspend fun deleteGroup(context: Context, dirPath: String) = withContext(Dispatchers.IO) {
        runCatching {
            val db = helper(context).writableDatabase
            db.beginTransaction()
            try {
                db.execSQL(
                    "DELETE FROM $GROUP_MEMBER WHERE group_id IN " +
                        "(SELECT group_id FROM $GROUP WHERE dir_path = ?)",
                    arrayOf(dirPath),
                )
                db.execSQL("DELETE FROM $GROUP WHERE dir_path = ?", arrayOf(dirPath))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            _version.value += 1
        }.onFailure { AppLog.w("similarity: deleting group '$dirPath' failed", it) }
    }

    /**
     * Writes [members] for [groupId], replacing rows with the same (uri, path).
     *
     * Dual-keyed like exclusions: a MediaStore rename keeps the URI but changes
     * the path, and a SAF rename does the reverse, so both halves are stored and a
     * superseded pair is dropped through [deleteGroupMembers].
     */
    suspend fun upsertGroupMembers(
        context: Context,
        groupId: Long,
        members: List<MemberEntry>,
    ) = withContext(Dispatchers.IO) {
        if (members.isEmpty()) return@withContext
        runCatching {
            val db = helper(context).writableDatabase
            db.beginTransaction()
            try {
                val values = ContentValues()
                for (member in members) {
                    values.clear()
                    values.put("uri", member.uri)
                    values.put("path", member.path)
                    values.put("group_id", groupId)
                    values.put("rel_path", member.relPath)
                    values.put("score", member.score)
                    values.put("added_at", member.addedAt)
                    db.insertWithOnConflict(
                        GROUP_MEMBER,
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
        }.onFailure { AppLog.w("similarity: writing ${members.size} member(s) failed", it) }
    }

    /** Members of [groupId], ordered by their path inside the group. */
    suspend fun groupMembers(context: Context, groupId: Long): List<GroupMemberRow> =
        withContext(Dispatchers.IO) {
            runCatching {
                val result = ArrayList<GroupMemberRow>()
                helper(context).readableDatabase.rawQuery(
                    "SELECT uri, path, group_id, rel_path, score, added_at " +
                        "FROM $GROUP_MEMBER WHERE group_id = ? ORDER BY rel_path, uri",
                    arrayOf(groupId.toString()),
                ).use { cursor -> while (cursor.moveToNext()) result += cursor.toMemberRow() }
                result
            }.onFailure { AppLog.w("similarity: reading members of group $groupId failed", it) }
                .getOrDefault(emptyList())
        }

    /**
     * Drops the given (uri, path) member rows, whatever group they belong to.
     *
     * The pair is the key: a renamed file is a new row written by
     * [upsertGroupMembers], and its old pair is removed here. Deletions are
     * chunked to stay under the SQLite bind-variable limit.
     */
    suspend fun deleteGroupMembers(
        context: Context,
        members: Collection<Pair<String, String>>,
    ) = withContext(Dispatchers.IO) {
        if (members.isEmpty()) return@withContext
        runCatching {
            val db = helper(context).writableDatabase
            db.beginTransaction()
            try {
                // 200 pairs = 400 bind variables, under the 999 older builds allow.
                members.chunked(200).forEach { chunk ->
                    val matches = chunk.joinToString(" OR ") { "(uri = ? AND path = ?)" }
                    val args = chunk.flatMap { listOf(it.first, it.second) }.toTypedArray()
                    db.execSQL("DELETE FROM $GROUP_MEMBER WHERE $matches", args)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            _version.value += 1
        }.onFailure { AppLog.w("similarity: deleting ${members.size} member(s) failed", it) }
    }

    /** The group a (uri, path) member row belongs to, or null when it is not one. */
    suspend fun memberGroupId(context: Context, uri: String, path: String): Long? =
        withContext(Dispatchers.IO) {
            runCatching {
                helper(context).readableDatabase.rawQuery(
                    "SELECT group_id FROM $GROUP_MEMBER WHERE uri = ? AND path = ?",
                    arrayOf(uri, path),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
            }.onFailure { AppLog.w("similarity: reading a member's group failed", it) }.getOrNull()
        }

    // -----------------------------------------------------------------------
    // Marker cache

    /**
     * Records the marker state of [dirs] (directory → contains a marker) as of
     * now.
     *
     * The cache is what the candidate pass resolves nearest ancestors against: the
     * filesystem stays the source of truth, but the hot path must not stat SAF
     * directories per photo. Refresh it on a changed file stamp, on any group
     * operation, and on a full sync; never in the candidate path itself.
     */
    suspend fun upsertMarkerCache(context: Context, dirs: Map<String, Boolean>) =
        withContext(Dispatchers.IO) {
            if (dirs.isEmpty()) return@withContext
            runCatching {
                val db = helper(context).writableDatabase
                val checkedAt = System.currentTimeMillis()
                db.beginTransaction()
                try {
                    val values = ContentValues()
                    for ((dirPath, hasMarker) in dirs) {
                        values.clear()
                        values.put("dir_path", dirPath)
                        values.put("has_marker", if (hasMarker) 1 else 0)
                        values.put("checked_at", checkedAt)
                        db.insertWithOnConflict(
                            MARKER_CACHE,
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
            }.onFailure {
                AppLog.w("similarity: writing ${dirs.size} marker cache row(s) failed", it)
            }
        }

    /**
     * Every directory currently known to contain `.foto_grouping.jsonc`.
     *
     * This is the complete input of the nearest-ancestor rule — feed it to
     * [MarkerResolver.nearestMarkedDir] — so a missing row would silently
     * ungroup a directory instead of exposing a stale one.
     */
    suspend fun markedDirs(context: Context): Set<String> = withContext(Dispatchers.IO) {
        runCatching {
            val result = HashSet<String>()
            helper(context).readableDatabase.rawQuery(
                "SELECT dir_path FROM $MARKER_CACHE WHERE has_marker = 1",
                null,
            ).use { cursor -> while (cursor.moveToNext()) result += cursor.getString(0) }
            result
        }.onFailure { AppLog.w("similarity: reading marked dirs failed", it) }
            .getOrDefault(emptySet())
    }

    /**
     * Forgets the marker state of [dirPaths] — directories that lost their marker
     * or no longer exist.
     */
    suspend fun deleteMarkerCache(context: Context, dirPaths: Collection<String>) =
        withContext(Dispatchers.IO) {
            if (dirPaths.isEmpty()) return@withContext
            runCatching {
                val db = helper(context).writableDatabase
                db.beginTransaction()
                try {
                    dirPaths.chunked(400).forEach { chunk ->
                        val placeholders = chunk.joinToString(",") { "?" }
                        db.execSQL(
                            "DELETE FROM $MARKER_CACHE WHERE dir_path IN ($placeholders)",
                            chunk.toTypedArray(),
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                _version.value += 1
            }.onFailure {
                AppLog.w("similarity: deleting ${dirPaths.size} marker cache row(s) failed", it)
            }
        }

    /** Drops rows whose state has not been confirmed since [checkedBefore] (epoch ms). */
    suspend fun pruneMarkerCache(context: Context, checkedBefore: Long) =
        withContext(Dispatchers.IO) {
            runCatching {
                helper(context).writableDatabase.execSQL(
                    "DELETE FROM $MARKER_CACHE WHERE checked_at < ?",
                    arrayOf<Any?>(checkedBefore),
                )
                _version.value += 1
            }.onFailure { AppLog.w("similarity: pruning the marker cache failed", it) }
        }

    // -----------------------------------------------------------------------

    private fun groupIdFor(db: SQLiteDatabase, dirPath: String): Long? =
        db.rawQuery(
            "SELECT group_id FROM $GROUP WHERE dir_path = ?",
            arrayOf(dirPath),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }

    private fun Cursor.toGroupRow(): GroupRow = GroupRow(
        groupId = getLong(0),
        dirPath = getString(1),
        createdAt = getLong(2),
        markerWritten = getInt(3) != 0,
        formatVersion = getInt(4),
    )

    private fun Cursor.toMemberRow(): GroupMemberRow = GroupMemberRow(
        uri = getString(0),
        path = getString(1),
        groupId = getLong(2),
        relPath = getString(3),
        score = if (isNull(4)) null else getInt(4),
        addedAt = getLong(5),
    )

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
            db.execSQL(
                """
                CREATE TABLE $GROUP (
                    group_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    dir_path TEXT NOT NULL UNIQUE,
                    created_at INTEGER NOT NULL,
                    marker_written INTEGER NOT NULL,
                    format_version INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE $GROUP_MEMBER (
                    uri TEXT NOT NULL,
                    path TEXT NOT NULL,
                    group_id INTEGER NOT NULL,
                    rel_path TEXT NOT NULL,
                    score INTEGER,
                    added_at INTEGER NOT NULL,
                    PRIMARY KEY (uri, path)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX idx_similarity_group_member_group ON $GROUP_MEMBER(group_id)",
            )
            db.execSQL(
                """
                CREATE TABLE $MARKER_CACHE (
                    dir_path TEXT PRIMARY KEY NOT NULL,
                    has_marker INTEGER NOT NULL,
                    checked_at INTEGER NOT NULL
                ) WITHOUT ROWID
                """.trimIndent(),
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Every table is derived from files we can re-read (the markers and
            // the ledgers are the source of truth), so rebuilding is correct and
            // cheaper than writing a migration. Drop children before parents.
            db.execSQL("DROP TABLE IF EXISTS $GROUP_MEMBER")
            db.execSQL("DROP TABLE IF EXISTS $GROUP")
            db.execSQL("DROP TABLE IF EXISTS $MARKER_CACHE")
            db.execSQL("DROP TABLE IF EXISTS $SIGNATURE")
            db.execSQL("DROP TABLE IF EXISTS $EXCLUDED")
            onCreate(db)
        }
    }
}
