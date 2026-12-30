package fool.akza.foto.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import fool.akza.foto.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Local, searchable index of the metadata each file carries.
 *
 * Reading EXIF is far too slow to repeat on every keystroke, so each file's
 * metadata is reduced to a set of weighted words once (see [MetadataIndexer])
 * and stored here. Search treats every word as a tag: the query's words are
 * tags, a file must carry all of them, and the files that survive are ranked by
 * how strongly each tag matched (see `FuzzyMatch.kt`), so a name or album hit
 * outranks a hit on the field label every photo shares.
 *
 * Three tables:
 * - `metadata_entry` — one row per file: what it is and the stamp that says
 *   whether the words are current.
 * - `metadata_word` — the weighted tags that file carries. Primary key order
 *   `(word, uri)` makes "which files have a tag starting with `can`" a range
 *   scan, and the weight travels with the tag so ranking needs no second read.
 * - `metadata_lexicon` — the distinct words, so a typo fallback can score a few
 *   thousand short strings instead of every row in the index.
 *
 * Nothing leaves the device: this is the same metadata the info sheet shows.
 */
object MetadataStore {

    private const val DB_NAME = "metadata.db"

    /**
     * 3 added the per-tag weight. The index is rebuilt from the files rather
     * than migrated, because what a word is (name, value or label) is known
     * while indexing and cannot be recovered from the old rows.
     */
    private const val DB_VERSION = 3
    private const val ENTRY = "metadata_entry"
    private const val WORD = "metadata_word"
    private const val LEXICON = "metadata_lexicon"

    /** Words kept per file; the tail of a very chatty EXIF block is not worth it. */
    private const val MaxWordsPerFile = 96

    /** One token longer than this is a blob, not a word. */
    private const val MaxTokenLength = 64

    /** Query tags considered; a 40-word "query" is someone leaning on a key. */
    private const val MaxQueryTokens = 6

    /** Words a single query tag may expand to (prefix or typo matches). */
    private const val MaxWordsPerToken = 400

    /** Lexicon entries scored for a typo fallback. */
    private const val MaxLexiconScan = 50_000

    /** URIs a single tag may return before we stop collecting. */
    private const val MaxHits = 5_000

    @Volatile private var helper: Helper? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _version = MutableStateFlow(0)

    /** Bumped when the index is discarded, so surfacing code re-runs its pass. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun helper(context: Context): Helper {
        helper?.let { return it }
        return synchronized(this) {
            helper ?: Helper(context.applicationContext).also { helper = it }
        }
    }

    /** Indexed stamps keyed by URI. */
    suspend fun stamps(context: Context): Map<String, String> = withContext(BackgroundWork.dispatcher) {
        runCatching {
            helper(context).readableDatabase.query(
                ENTRY,
                arrayOf("uri", "stamp"),
                null,
                null,
                null,
                null,
                null,
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1))
                }
            }
        }.onFailure {
            AppLog.w("metadata: stamp read failed", it)
        }.getOrDefault(emptyMap())
    }

    /**
     * One file's finished tags, waiting to be written. The indexer reads a wave
     * of files in parallel and hands the results over as a list, so the writes
     * land in one transaction instead of one commit (and one fsync) per file.
     */
    internal data class Entry(
        val item: MediaItem,
        val words: List<SearchWord>,
        val stamp: String,
    )

    /** One file that carries every query tag, and how strongly they matched. */
    data class Hit(val uri: String, val score: Int)

    /**
     * Replaces the words of every [entries] item in a single transaction.
     *
     * SQLite has one writer anyway, so batching is both faster and simpler than
     * letting the parallel readers commit on their own: the caller keeps writing
     * on one thread while the reads fan out.
     */
    internal suspend fun upsertAll(context: Context, entries: List<Entry>) =
        withContext(BackgroundWork.writerDispatcher) {
        if (entries.isEmpty()) return@withContext
        var clearWords: android.database.sqlite.SQLiteStatement? = null
        var insertWord: android.database.sqlite.SQLiteStatement? = null
        var insertLexicon: android.database.sqlite.SQLiteStatement? = null
        runCatching {
            val db = helper(context).writableDatabase
            val indexedAt = System.currentTimeMillis()
            db.beginTransaction()
            try {
                clearWords = db.compileStatement("DELETE FROM $WORD WHERE uri = ?")
                insertWord = db.compileStatement(
                    "INSERT OR REPLACE INTO $WORD(word, uri, weight) VALUES(?, ?, ?)",
                )
                insertLexicon = db.compileStatement(
                    "INSERT OR IGNORE INTO $LEXICON(word) VALUES(?)",
                )
                val values = ContentValues()
                // A wave shares most of its words (same camera, same album), so the
                // lexicon is filled once per distinct word rather than once per file.
                val waveWords = LinkedHashSet<String>()
                entries.forEach { entry ->
                    val uri = entry.item.uri.toString()
                    values.clear()
                    values.put("uri", uri)
                    values.put("display_name", entry.item.displayName)
                    values.put("bucket_name", entry.item.bucketName)
                    values.put("mime_type", entry.item.mimeType)
                    values.put("stamp", entry.stamp)
                    values.put("indexed_at", indexedAt)
                    db.insertWithOnConflict(
                        ENTRY,
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                    clearWords!!.bindString(1, uri)
                    clearWords!!.executeUpdateDelete()
                    entry.words.forEach { word ->
                        insertWord!!.bindString(1, word.word)
                        insertWord!!.bindString(2, uri)
                        insertWord!!.bindLong(3, word.weight.toLong())
                        insertWord!!.executeInsert()
                        waveWords.add(word.word)
                    }
                }
                waveWords.forEach { word ->
                    insertLexicon!!.bindString(1, word)
                    insertLexicon!!.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }.onFailure {
            AppLog.w("metadata: write failed for ${entries.size} entries", it)
        }
        clearWords?.close()
        insertWord?.close()
        insertLexicon?.close()
    }

    /**
     * Files carrying every tag of [rawQuery], best match first.
     *
     * Each query word is a tag and each tag is a filter, so adding a word narrows
     * the results. The survivors are ranked by how strongly each tag matched:
     * exact before prefix before a forgiven typo, and an identity or value tag
     * before a field label every file shares.
     */
    suspend fun search(context: Context, rawQuery: String): List<Hit> =
        withContext(Dispatchers.IO) {
            val tags = tokenizeForSearch(rawQuery).distinct().take(MaxQueryTokens)
            if (tags.isEmpty()) return@withContext emptyList()
            try {
                val db = helper(context).readableDatabase
                var ranked: Map<String, Int>? = null
                for (tag in tags) {
                    currentCoroutineContext().ensureActive()
                    val scores = scoresForTag(db, tag)
                    if (scores.isEmpty()) return@withContext emptyList()
                    val next = ranked?.let { intersectScores(it, scores) } ?: scores
                    if (next.isEmpty()) return@withContext emptyList()
                    ranked = next
                }
                ranked.orEmpty()
                    .map { (uri, score) -> Hit(uri, score) }
                    .sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.uri })
                    .take(MaxHits)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("metadata: search failed", e)
                emptyList()
            }
        }

    /** Keeps the files both tags matched, adding up what each tag contributes. */
    private fun intersectScores(left: Map<String, Int>, right: Map<String, Int>): Map<String, Int> {
        val (small, large) = if (left.size <= right.size) left to right else right to left
        return buildMap {
            small.forEach { (uri, score) ->
                large[uri]?.let { put(uri, score + it) }
            }
        }
    }

    /** uri → best score [tag] reaches for that file, or empty when it matches none. */
    private suspend fun scoresForTag(db: SQLiteDatabase, tag: String): Map<String, Int> {
        val prefixWords = wordsWithPrefix(db, tag)
        if (prefixWords.isNotEmpty()) return scoresForWords(db, tag, prefixWords, fuzzy = false)
        // Typos only matter when the prefix scan found nothing, which is exactly
        // the "I mistyped it" case.
        val fuzzyWords = wordsWithinEdits(db, tag)
        return if (fuzzyWords.isEmpty()) emptyMap()
        else scoresForWords(db, tag, fuzzyWords, fuzzy = true)
    }

    /**
     * Scores every file carrying one of [words] in SQL, so ranking never pulls
     * the matching rows back: one row per file, best tag strength already kept.
     */
    private suspend fun scoresForWords(
        db: SQLiteDatabase,
        tag: String,
        words: List<String>,
        fuzzy: Boolean,
    ): Map<String, Int> {
        val out = HashMap<String, Int>()
        var scanned = 0
        for (chunk in words.chunked(400)) {
            currentCoroutineContext().ensureActive()
            val placeholders = chunk.joinToString(",") { "?" }
            // A fuzzy word matched by definition; a prefix-range word is exact
            // when it equals the tag and a prefix otherwise.
            val score = if (fuzzy) {
                "MAX(weight)"
            } else {
                "MAX(weight * CASE WHEN word = ? THEN 3 ELSE 2 END)"
            }
            val args = if (fuzzy) chunk.toTypedArray() else arrayOf(tag) + chunk
            db.rawQuery(
                "SELECT uri, $score FROM $WORD WHERE word IN ($placeholders) " +
                    "GROUP BY uri ORDER BY 2 DESC LIMIT $MaxHits",
                args,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val value = cursor.getInt(1)
                    if (value > (out[uri] ?: 0)) out[uri] = value
                    if ((++scanned and 1023) == 0) currentCoroutineContext().ensureActive()
                }
            }
        }
        return out
    }

    /** Distinct indexed words that start with [token]. */
    private suspend fun wordsWithPrefix(db: SQLiteDatabase, token: String): List<String> =
        db.rawQuery(
            "SELECT word FROM $LEXICON WHERE word >= ? AND word < ? LIMIT $MaxWordsPerToken",
            arrayOf(token, token + '\uFFFF'),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }

    /**
     * Typo fallback: score the lexicon's words of a plausible length. This only
     * runs when the prefix scan found nothing, which is exactly the "I mistyped
     * it" case.
     */
    private suspend fun wordsWithinEdits(db: SQLiteDatabase, token: String): List<String> {
        val budget = maxEditsFor(token)
        if (budget == 0) return emptyList()
        // Literals, not bound arguments: rawQuery binds everything as TEXT, and
        // SQLite compares a TEXT '7' as greater than any INTEGER, which would
        // make `length(word) BETWEEN '5' AND '7'` always false.
        val minLength = token.length - budget
        val maxLength = token.length + budget
        return db.rawQuery(
            "SELECT word FROM $LEXICON WHERE length(word) BETWEEN $minLength AND $maxLength " +
                "LIMIT $MaxLexiconScan",
            null,
        ).use { cursor ->
            buildList {
                var scanned = 0
                while (cursor.moveToNext()) {
                    if ((++scanned and 255) == 0) currentCoroutineContext().ensureActive()
                    val word = cursor.getString(0)
                    if (matchToken(token, word) == TokenMatch.FUZZY) {
                        add(word)
                        if (size >= MaxWordsPerToken) break
                    }
                }
            }
        }
    }

    /**
     * Throws the whole index away and asks for a new pass. Used when something
     * that changes what a file yields (the photo-location grant) flips, because
     * the files themselves did not change.
     */
    fun invalidate(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val db = helper(app).writableDatabase
                db.beginTransaction()
                try {
                    db.delete(ENTRY, null, null)
                    db.delete(WORD, null, null)
                    db.delete(LEXICON, null, null)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }.onSuccess { _version.update { it + 1 } }
                .onFailure { AppLog.w("metadata: invalidate failed", it) }
        }
    }

    /** How many files the index currently knows about. */
    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        runCatching {
            helper(context).readableDatabase
                .rawQuery("SELECT COUNT(*) FROM $ENTRY", null)
                .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }.getOrDefault(0)
    }

    /** Bytes the index occupies on disk, WAL included, so Settings can show it. */
    fun diskBytes(context: Context): Long {
        val db = context.applicationContext.getDatabasePath(DB_NAME)
        return listOf(db, java.io.File("${db.path}-wal"), java.io.File("${db.path}-shm"))
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    /**
     * Empties the index and gives the space back to the filesystem.
     *
     * Unlike [invalidate] this does not ask for a rebuild: it is the user asking
     * for the stored words to be gone, so the index stays empty until the library
     * loads again (app start, pull-to-refresh), which rebuilds it from the files.
     */
    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val db = helper(context).writableDatabase
            db.beginTransaction()
            try {
                db.delete(ENTRY, null, null)
                db.delete(WORD, null, null)
                db.delete(LEXICON, null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // The word table is the bulk of the file: without compacting, the tens
            // of megabytes an index of a big library grew to would stay allocated.
            db.execSQL("VACUUM")
            // Under WAL the compacted pages are still in the log; folding them into
            // the database is what actually returns the bytes to the filesystem.
            db.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
        }.onFailure {
            AppLog.w("metadata: clear failed", it)
        }
    }

    /** Drops rows for files that no longer exist in the library. */
    suspend fun prune(context: Context, keep: Collection<String>) =
        withContext(BackgroundWork.dispatcher) {
        runCatching {
            val db = helper(context).writableDatabase
            val indexed = db.query(ENTRY, arrayOf("uri"), null, null, null, null, null)
                .use { cursor ->
                    buildSet {
                        while (cursor.moveToNext()) add(cursor.getString(0))
                    }
                }
            val keepSet = if (keep is Set) keep else keep.toSet()
            val stale = indexed - keepSet
            if (stale.isEmpty()) return@withContext
            db.beginTransaction()
            try {
                stale.chunked(400).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.delete(ENTRY, "uri IN ($placeholders)", chunk.toTypedArray())
                    db.delete(WORD, "uri IN ($placeholders)", chunk.toTypedArray())
                }
                // Words orphaned by the deletes above must not keep matching.
                db.execSQL(
                    "DELETE FROM $LEXICON WHERE NOT EXISTS " +
                        "(SELECT 1 FROM $WORD WHERE $WORD.word = $LEXICON.word)",
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }.onFailure {
            AppLog.w("metadata: prune failed", it)
        }
    }

    /**
     * The tags that make [item] findable: its name, album and path, its MIME
     * type, and every metadata label and value the info sheet shows. Identity
     * comes first, so the per-file cap always keeps the words that name a file.
     */
    internal fun buildSearchWords(
        label: (Int) -> String,
        item: MediaItem,
        sections: List<MetadataSection>,
    ): List<SearchWord> {
        val words = LinkedHashMap<String, Int>()
        buildItemWords(item).forEach { words.putKeepingStrongest(it.word, it.weight) }
        metadataWords(label, sections).forEach { words.putKeepingStrongest(it.word, it.weight) }
        return words.toSearchWords()
    }

    /** The name/album/path/type a file is findable by even if it can't be read. */
    internal fun buildItemWords(item: MediaItem): List<SearchWord> =
        itemWords(item.displayName, item.bucketName, item.relativePath, item.mimeType)

    /** [buildItemWords] over plain strings, so the weighting is testable. */
    internal fun itemWords(
        displayName: String?,
        bucketName: String?,
        relativePath: String?,
        mimeType: String?,
    ): List<SearchWord> {
        val words = LinkedHashMap<String, Int>()
        listOfNotNull(displayName, bucketName, relativePath)
            .forEach { words.addSearchWords(it, IdentityWeight) }
        // The type is a weak tag: every JPEG in the library shares it.
        mimeType?.let { words.addSearchWords(it, LabelWeight) }
        return words.toSearchWords()
    }

    /** The words a metadata block contributes, in display order. */
    internal fun metadataWords(
        label: (Int) -> String,
        sections: List<MetadataSection>,
    ): List<SearchWord> {
        val words = LinkedHashMap<String, Int>()
        sections.forEach { section ->
            section.fields.forEach { field ->
                val fieldLabel = when (val l = field.label) {
                    is MetadataLabel.Res -> label(l.id)
                    is MetadataLabel.Tag -> l.name
                }
                val value = when (val v = field.value) {
                    is MetadataValue.Text -> v.text
                    is MetadataValue.Res -> label(v.id)
                }
                // A label is what the row is called, a value is what the file
                // actually carries, so the value is the stronger tag.
                words.addSearchWords(fieldLabel, LabelWeight)
                words.addSearchWords(value, ValueWeight)
            }
        }
        return words.toSearchWords()
    }

    /** Adds [text]'s tokens at [weight], keeping the strongest weight per word. */
    private fun MutableMap<String, Int>.addSearchWords(text: String, weight: Int) {
        tokenizeForSearch(text).forEach { token ->
            if (token.length <= MaxTokenLength) putKeepingStrongest(token, weight)
        }
    }

    private fun MutableMap<String, Int>.putKeepingStrongest(word: String, weight: Int) {
        val known = this[word]
        if (known == null || weight > known) this[word] = weight
    }

    private fun Map<String, Int>.toSearchWords(): List<SearchWord> =
        entries.take(MaxWordsPerFile).map { SearchWord(it.key, it.value) }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

        init {
            // The index is written in the background while the search screen may be
            // reading it, so run in WAL: readers then see the last committed
            // snapshot instead of waiting for the writer to finish, and commits are
            // an append rather than a journal rewrite.
            setWriteAheadLoggingEnabled(true)
        }

        override fun onConfigure(db: SQLiteDatabase) {
            // Every row here is derived from a file we can read again, so a
            // crash or power loss may cost the last few seconds of indexing but
            // must never cost a corrupt index. That is exactly what NORMAL under
            // WAL guarantees, and it drops the fsync per commit that made a pass
            // wait on storage.
            db.execSQL("PRAGMA synchronous = NORMAL")
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE $ENTRY (
                    uri TEXT PRIMARY KEY NOT NULL,
                    display_name TEXT,
                    bucket_name TEXT,
                    mime_type TEXT,
                    stamp TEXT NOT NULL,
                    indexed_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE $WORD (
                    word TEXT NOT NULL,
                    uri TEXT NOT NULL,
                    weight INTEGER NOT NULL,
                    PRIMARY KEY (word, uri)
                ) WITHOUT ROWID
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_metadata_word_uri ON $WORD(uri)")
            db.execSQL(
                """
                CREATE TABLE $LEXICON (
                    word TEXT PRIMARY KEY NOT NULL
                ) WITHOUT ROWID
                """.trimIndent(),
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // The index is derived from the files themselves, so dropping it on a
            // schema change is correct: dropping the stamps is what makes the
            // next pass re-read every file and fill the new columns.
            db.execSQL("DROP TABLE IF EXISTS $ENTRY")
            db.execSQL("DROP TABLE IF EXISTS $WORD")
            db.execSQL("DROP TABLE IF EXISTS $LEXICON")
            onCreate(db)
        }
    }
}
