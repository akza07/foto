package fool.akza.foto.data

import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dedicated low-priority workers for derived background passes: metadata
 * indexing, similarity fingerprinting/grouping and background cache warming.
 *
 * Running these on [kotlinx.coroutines.Dispatchers.IO] gave every reader the
 * scheduler's default priority. A multi-reader index pass could then take most
 * of the CPU and storage queue from the main/render threads, which showed up as
 * scroll and input jank while the library was being indexed.
 *
 * This keeps one small shared pool, puts its threads in Android's background
 * priority class (lower CPU and I/O priority), and caps the total number of
 * concurrent background jobs so the metadata, similarity and thumbnail
 * pipelines cannot multiply their worker counts into each other's headroom.
 */
internal object BackgroundWork {
    private val cores = Runtime.getRuntime().availableProcessors()

    /** Concurrent background jobs. Leaves most of the machine to the UI. */
    val parallelism: Int = (cores / 2).coerceIn(1, 3)

    private val nextThreadId = AtomicInteger(0)

    private fun lowPriorityPool(size: Int, prefix: String): CoroutineDispatcher {
        val executor = Executors.newFixedThreadPool(size) { task ->
            Thread({
                // 10 = THREAD_PRIORITY_BACKGROUND. Guarded because JVM unit
                // tests see android.os.Process as a throwing stub.
                runCatching {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                }
                task.run()
            }, "$prefix-${nextThreadId.incrementAndGet()}").apply {
                isDaemon = true
            }
        }
        return executor.asCoroutineDispatcher()
    }

    /** Shared low-priority pool for readers, decoders and background cache work. */
    val dispatcher: CoroutineDispatcher = lowPriorityPool(parallelism, "foto-bg")

    /**
     * One dedicated low-priority writer thread for SQLite commits. Keeping it
     * separate from the reader pool means a blocking read can never queue the
     * writer behind it, and the writer drains batches as soon as they arrive.
     */
    val writerDispatcher: CoroutineDispatcher = lowPriorityPool(1, "foto-bg-writer")
}
