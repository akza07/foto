package fool.akza.foto.data.thumbnails

import android.content.Context
import android.os.SystemClock
import fool.akza.foto.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Persistent store of one BlurHash per thumbnail, so a tile can paint a blurred
 * version of its photo on the first frame instead of a black tile.
 *
 * Layout: `filesDir/blur_cache/<thumbnail cache key>.bh`, a plain text sidecar
 * next to (not inside) the thumbnail JPEG. App-private like the rest of the
 * preview caches, and excluded from backup by the same rules.
 *
 * Two invariants keep the UI cheap:
 *  - [get] reads *memory only* — the composition thread never touches the disk.
 *  - the map is filled ahead of the tiles: [preload] reads the sidecars in
 *    parallel batches at start-up, and [ThumbCache] writes a hash as soon as it
 *    decodes a thumbnail, so a tile that misses has a shimmer rather than a
 *    blocking read.
 *
 * [version] ticks (throttled) when new placeholders land, which is what makes an
 * already-composed tile swap its shimmer for the blurred photo.
 */
object BlurHashStore {

    private const val DIR_NAME = "blur_cache"
    private const val SUFFIX = ".bh"

    /** Sidecars read concurrently while preloading; small enough to stay kind to flash. */
    private const val PRELOAD_BATCH = 16

    /**
     * Minimum gap between [version] ticks. A cold library derives placeholders
     * in bursts of hundreds; one flow update per write would recompose the whole
     * grid for no visual gain.
     */
    private const val VERSION_THROTTLE_MS = 250L

    /** Bounded read for a sidecar; a corrupt file must not be able to hurt us. */
    private const val MAX_HASH_CHARS = 256

    private val memory = ConcurrentHashMap<String, String>()

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private val preloaded = AtomicBoolean(false)
    private val preloading = AtomicBoolean(false)
    private val emitLock = Any()
    private var lastEmitAt = 0L
    private var trailingEmitScheduled = false

    /**
     * Keys whose sidecar we know is on disk, so a repeat [put] of the same hash
     * doesn't rewrite the file (video posters re-derive their placeholder on
     * every open). A failed write never lands here, so it is retried.
     */
    private val persisted = ConcurrentHashMap.newKeySet<String>()

    /** Scope for the one deferred emission the throttle owes the UI. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Makes each writer's temp file name unique (see [put]). */
    private val tmpSequence = AtomicLong(0)

    /**
     * The blurhash for [key] (see `ThumbCache.keyFor`), or null when it has not
     * been derived yet. Memory-only by design: called from composition.
     */
    fun get(key: String): String? = memory[key]

    /**
     * Persists [hash] for [key] and publishes it to the UI. Callers are
     * background workers, never the UI.
     *
     * The sidecar is written to a per-writer temp file and renamed into place,
     * which is an atomic replace: a reader (preload) either sees the old file or
     * the complete new one, never a half-written hash, and two workers deriving
     * the same key cannot interleave on one temp path.
     *
     * Returns false when the write failed — the in-memory copy is kept either
     * way so the current process still shows the placeholder.
     */
    fun put(context: Context, key: String, hash: String): Boolean {
        if (key.isEmpty() || hash.isEmpty() || !BlurHash.isValid(hash)) return false
        val previous = memory.put(key, hash)
        if (previous == hash && key in persisted) return true
        val written = try {
            val target = fileFor(context, key)
            val tmp = File(target.parentFile, "$key.${tmpSequence.incrementAndGet()}.tmp")
            try {
                tmp.writeText(hash)
                if (tmp.renameTo(target)) {
                    persisted.add(key)
                    true
                } else {
                    try { tmp.delete() } catch (_: Exception) {}
                    false
                }
            } catch (e: Exception) {
                try { tmp.delete() } catch (_: Exception) {}
                throw e
            }
        } catch (e: Exception) {
            AppLog.w("blurhash: couldn't persist placeholder for $key", e)
            false
        }
        emitVersion()
        return written
    }

    /**
     * Reads every sidecar into memory ahead of the grid, in parallel batches.
     * Runs once per process: the map is the source of truth afterwards, and
     * re-reading thousands of tiny files on an activity restart would be waste.
     *
     * Cancellable, and the latch is released if it is: an activity restart during
     * start-up must not leave the process without placeholders.
     */
    suspend fun preload(context: Context) =
        withContext(fool.akza.foto.data.BackgroundWork.dispatcher) {
        if (preloaded.get()) return@withContext
        if (!preloading.compareAndSet(false, true)) return@withContext
        try {
            val dir = File(context.filesDir, DIR_NAME)
            val files = try {
                dir.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) }
            } catch (e: Exception) {
                AppLog.w("blurhash: couldn't list placeholder cache", e)
                null
            }.orEmpty()
            if (files.isEmpty()) {
                preloaded.set(true)
                return@withContext
            }
            val startedAt = System.currentTimeMillis()
            files.toList().chunked(PRELOAD_BATCH).forEach { batch ->
                val loaded = coroutineScope {
                    batch.map { file ->
                        async(fool.akza.foto.data.BackgroundWork.dispatcher) {
                            readHash(file)?.let { file.nameWithoutExtension to it }
                        }
                    }.awaitAll()
                }
                loaded.filterNotNull().forEach { (key, hash) ->
                    memory.putIfAbsent(key, hash)
                    persisted.add(key)
                }
                emitVersion()
            }
            emitVersion(force = true)
            preloaded.set(true)
            AppLog.d("blurhash: preloaded ${memory.size} placeholders in ${System.currentTimeMillis() - startedAt}ms")
        } finally {
            preloading.set(false)
        }
    }

    /**
     * Releases the preload latch after `ThumbCache.shutdown()` cancelled it, so
     * the next activity create runs the scan instead of finding a latch that a
     * dead coroutine will never clear.
     */
    fun abortPreload() {
        preloading.set(false)
    }

    /** Drops one placeholder (its thumbnail was deleted or replaced). */
    fun evict(context: Context, key: String) {
        val removed = memory.remove(key) != null
        persisted.remove(key)
        try {
            fileFor(context, key).delete()
        } catch (_: Exception) {
        }
        if (removed) emitVersion(force = true)
    }

    /** Drops every placeholder, on disk and in memory. */
    fun clear(context: Context) {
        memory.clear()
        persisted.clear()
        try {
            File(context.filesDir, DIR_NAME).let { dir ->
                dir.listFiles()?.forEach { it.deleteRecursively() }
            }
        } catch (e: Exception) {
            AppLog.w("blurhash: couldn't clear placeholder cache", e)
        }
        BlurHashBitmaps.clear()
        emitVersion(force = true)
    }

    /** On-disk size of the placeholder cache, for the Settings storage tally. */
    fun totalBytes(context: Context): Long = try {
        File(context.filesDir, DIR_NAME)
            .takeIf { it.exists() }
            ?.walkTopDown()
            ?.filter { it.isFile }
            ?.sumOf { it.length() }
            ?: 0L
    } catch (_: Exception) {
        0L
    }

    private fun fileFor(context: Context, key: String): File {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        return File(dir, key + SUFFIX)
    }

    private fun readHash(file: File): String? = try {
        if (file.length() > MAX_HASH_CHARS * 2L) {
            null
        } else {
            file.readText().trim().takeIf { BlurHash.isValid(it) }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Publishes a new [version], at most once per [VERSION_THROTTLE_MS].
     *
     * Throttled *and* trailing: a write inside the window schedules the owed
     * emission instead of dropping it. Dropping it would strand tiles that were
     * composed during that window — they hold a null placeholder in `remember`
     * and would shimmer until something else bumped the flow.
     */
    private fun emitVersion(force: Boolean = false) {
        // >0: schedule after that many ms; 0: emit now; <0: a trailing emission
        // is already queued for this window, nothing to do.
        var scheduleAfter = -1L
        synchronized(emitLock) {
            val now = SystemClock.uptimeMillis()
            val elapsed = now - lastEmitAt
            if (force || elapsed >= VERSION_THROTTLE_MS) {
                lastEmitAt = now
                scheduleAfter = 0L
            } else if (!trailingEmitScheduled) {
                trailingEmitScheduled = true
                scheduleAfter = VERSION_THROTTLE_MS - elapsed
            }
        }
        if (scheduleAfter == 0L) {
            _version.update { it + 1 }
            return
        }
        if (scheduleAfter < 0L) return
        scope.launch {
            var remaining = scheduleAfter
            while (true) {
                delay(remaining)
                val next = synchronized(emitLock) {
                    val now = SystemClock.uptimeMillis()
                    val elapsed = now - lastEmitAt
                    if (elapsed >= VERSION_THROTTLE_MS) {
                        lastEmitAt = now
                        trailingEmitScheduled = false
                        0L
                    } else {
                        // A forced emission (evict/clear) moved the window while
                        // this job was waiting. Wait out the rest of it instead of
                        // dropping the change: the write that queued this job has
                        // not been published yet.
                        VERSION_THROTTLE_MS - elapsed
                    }
                }
                if (next == 0L) {
                    _version.update { it + 1 }
                    return@launch
                }
                remaining = next
            }
        }
    }
}
