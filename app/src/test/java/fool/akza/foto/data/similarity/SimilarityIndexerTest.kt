package fool.akza.foto.data.similarity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the indexer's framework-free decisions. Same convention as
 * [fool.akza.foto.data.MetadataIndexerTest]: only the pure `internal` helpers
 * are covered, because the project has no Robolectric and the SQLite/decode
 * layers cannot run on the JVM.
 */
class SimilarityIndexerTest {

    @Test
    fun `a complete list prunes`() {
        assertTrue(SimilarityIndexer.shouldPrune(complete = true, itemCount = 3))
    }

    @Test
    fun `a partial list never prunes`() {
        // The launch snapshot carries only its first screen. Pruning from it
        // deleted every signature it did not see, so the real scan then re-read
        // the whole library on every launch.
        assertFalse(SimilarityIndexer.shouldPrune(complete = false, itemCount = 3))
    }

    @Test
    fun `an empty list never prunes`() {
        // Not proof of an empty library: filters or an expired SAF grant can
        // empty it, and wiping the index on that would be silent data loss.
        assertFalse(SimilarityIndexer.shouldPrune(complete = true, itemCount = 0))
        assertFalse(SimilarityIndexer.shouldPrune(complete = false, itemCount = 0))
    }

    @Test
    fun `worker count respects pending size and the shared budget`() {
        assertEquals(0, SimilarityIndexer.workerCount(pending = 0, maxWorkers = 3))
        assertEquals(1, SimilarityIndexer.workerCount(pending = 1, maxWorkers = 3))
        assertEquals(2, SimilarityIndexer.workerCount(pending = 2, maxWorkers = 3))
        assertEquals(3, SimilarityIndexer.workerCount(pending = 10, maxWorkers = 3))
        // A bad cap still leaves one worker rather than stalling the pass.
        assertEquals(1, SimilarityIndexer.workerCount(pending = 10, maxWorkers = 0))
    }
}
