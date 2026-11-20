package fool.akza.foto.data.similarity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the JSONC library behind `.foto_grouping.jsonc` and
 * `.foto_rejections.jsonc`. The dialect and the field shapes are an external
 * contract (`docs/grouping-spec.md`), so the spec's own examples are pasted
 * here verbatim and must keep parsing.
 */
class GroupJsoncTest {

    // Spec §4.1 example, verbatim (comments and all).
    private val groupExample = """
        {
          // Foto similarity-group snapshot — spec: docs/grouping-spec.md
          // Membership = files under this directory, recursively.
          // Nearest marker wins: a nested .foto_grouping.jsonc owns its subtree.
          "format": 1,
          "created": "2026-11-02T14:33:05+07:00",
          "updated": "2026-11-04T09:12:44+07:00",
          "algorithm": "phash",          // phash | dhash | ahash | whash
          "threshold": 10,               // max hamming distance used at creation
          "best": "IMG_4821.jpg",
          "files": [
            // name = path relative to this folder; score = similarity vs the best
            // copy, at the time the file was added.
            { "name": "IMG_4821.jpg", "score": 100, "added": "2026-11-02T14:33:05+07:00" },
            { "name": "IMG_4823.jpg", "score": 96,  "added": "2026-11-02T14:33:05+07:00" },
            { "name": "sub/IMG_4824.jpg", "score": 94, "added": "2026-11-04T09:12:44+07:00" }
          ]
        }
    """.trimIndent()

    // Spec §4.2 example, verbatim.
    private val ledgerExample = """
        {
          // Foto rejection ledger — spec: docs/grouping-spec.md
          // Paths are relative to this tree's root. phash + bytes are the stable
          // fallback identity when a file has been moved or renamed.
          "format": 1,
          "rejections": [
            {
              "path": "Camera/IMG_4901.jpg",
              "phash": "9e1ac73b55f0e2d1",
              "bytes": 4021180,
              "reason": "not_similar",   // not_similar | kept
              "rejected": "2026-11-04T09:12:44+07:00"
            }
          ]
        }
    """.trimIndent()

    private val fullSnapshot = GroupSnapshot(
        format = GroupJsonc.FormatVersion,
        created = "2026-11-02T14:33:05+07:00",
        updated = "2026-11-04T09:12:44+07:00",
        algorithm = "whash",
        threshold = 8,
        best = "IMG_4821.jpg",
        files = listOf(
            GroupFileEntry("IMG_4821.jpg", 100, "2026-11-02T14:33:05+07:00"),
            GroupFileEntry("IMG_4823.jpg", 96, "2026-11-02T14:33:05+07:00"),
            GroupFileEntry("sub/IMG_4824.jpg", 94, "2026-11-04T09:12:44+07:00"),
        ),
    )

    private val fullLedger = RejectionLedger(
        format = GroupJsonc.FormatVersion,
        rejections = listOf(
            RejectionEntry(
                path = "Camera/IMG_4901.jpg",
                phash = "9e1ac73b55f0e2d1",
                bytes = 4_021_180L,
                reason = "not_similar",
                rejected = "2026-11-04T09:12:44+07:00",
            ),
            RejectionEntry(
                path = "Camera/IMG_4902.jpg",
                phash = null,
                bytes = null,
                reason = "kept",
                rejected = "2026-11-04T09:13:00+07:00",
            ),
        ),
    )

    // ---- Round-trip -------------------------------------------------------

    @Test
    fun `a snapshot round-trips`() {
        assertEquals(fullSnapshot, GroupJsonc.parseGroupSnapshot(GroupJsonc.renderGroupSnapshot(fullSnapshot)))
    }

    @Test
    fun `a ledger round-trips`() {
        assertEquals(fullLedger, GroupJsonc.parseRejectionLedger(GroupJsonc.renderRejectionLedger(fullLedger)))
    }

    @Test
    fun `optional snapshot fields may be absent and come back null`() {
        val minimal = GroupSnapshot(
            format = 1,
            created = "2026-11-02T14:33:05+07:00",
            updated = "2026-11-02T14:33:05+07:00",
            algorithm = null,
            threshold = null,
            best = null,
            files = emptyList(),
        )
        val rendered = GroupJsonc.renderGroupSnapshot(minimal)
        assertFalse(rendered.contains("\"algorithm\""))
        assertEquals(minimal, GroupJsonc.parseGroupSnapshot(rendered))
    }

    @Test
    fun `entries with only a name parse`() {
        val text = """
            {
              "format": 1,
              "created": "2026-11-02T14:33:05+07:00",
              "updated": "2026-11-02T14:33:05+07:00",
              "files": [
                { "name": "IMG_4821.jpg" },
                { "name": "IMG_4822.jpg", "score": 91 }
              ]
            }
        """.trimIndent()
        val snapshot = GroupJsonc.parseGroupSnapshot(text)
        assertNotNull(snapshot)
        assertEquals(
            listOf(
                GroupFileEntry("IMG_4821.jpg", null, null),
                GroupFileEntry("IMG_4822.jpg", 91, null),
            ),
            snapshot!!.files,
        )
    }

    @Test
    fun `strings with quotes and newlines round-trip`() {
        val awkward = fullSnapshot.copy(
            best = "a \"quoted\" \\ name.jpg\nline two",
            files = listOf(GroupFileEntry("tab\there.jpg", 100, "2026-11-02T14:33:05+07:00")),
        )
        assertEquals(awkward, GroupJsonc.parseGroupSnapshot(GroupJsonc.renderGroupSnapshot(awkward)))
    }

    // ---- Parsing the spec's own examples ----------------------------------

    @Test
    fun `the spec's group snapshot example parses`() {
        val snapshot = GroupJsonc.parseGroupSnapshot(groupExample)
        assertNotNull(snapshot)
        snapshot!!
        assertEquals(1, snapshot.format)
        assertEquals("2026-11-02T14:33:05+07:00", snapshot.created)
        assertEquals("2026-11-04T09:12:44+07:00", snapshot.updated)
        assertEquals("phash", snapshot.algorithm)
        assertEquals(10, snapshot.threshold)
        assertEquals("IMG_4821.jpg", snapshot.best)
        assertEquals(
            listOf(
                GroupFileEntry("IMG_4821.jpg", 100, "2026-11-02T14:33:05+07:00"),
                GroupFileEntry("IMG_4823.jpg", 96, "2026-11-02T14:33:05+07:00"),
                GroupFileEntry("sub/IMG_4824.jpg", 94, "2026-11-04T09:12:44+07:00"),
            ),
            snapshot.files,
        )
    }

    @Test
    fun `the spec's rejection ledger example parses`() {
        val ledger = GroupJsonc.parseRejectionLedger(ledgerExample)
        assertNotNull(ledger)
        assertEquals(1, ledger!!.format)
        assertEquals(
            listOf(
                RejectionEntry(
                    path = "Camera/IMG_4901.jpg",
                    phash = "9e1ac73b55f0e2d1",
                    bytes = 4_021_180L,
                    reason = "not_similar",
                    rejected = "2026-11-04T09:12:44+07:00",
                ),
            ),
            ledger.rejections,
        )
    }

    // ---- Dialect ----------------------------------------------------------

    @Test
    fun `line comments, trailing commas and blank lines are accepted`() {
        val text = """
            // leading comment

            {
              // comment before a field
              "format": 1, // comment after a field
              "created": "2026-11-02T14:33:05+07:00",

              "updated": "2026-11-02T14:33:05+07:00",
              "files": [
                { "name": "a.jpg", "score": 100, },
                // comment between entries
                { "name": "b.jpg", },
              ],
            }
        """.trimIndent()
        val snapshot = GroupJsonc.parseGroupSnapshot(text)
        assertNotNull(snapshot)
        assertEquals(
            listOf(
                GroupFileEntry("a.jpg", 100, null),
                GroupFileEntry("b.jpg", null, null),
            ),
            snapshot!!.files,
        )
    }

    @Test
    fun `block comments are not part of the dialect`() {
        val text = """
            {
              /* not allowed */
              "format": 1,
              "created": "2026-11-02T14:33:05+07:00",
              "updated": "2026-11-02T14:33:05+07:00",
              "files": []
            }
        """.trimIndent()
        assertNull(GroupJsonc.parseGroupSnapshot(text))
        assertNull(GroupJsonc.parseRejectionLedger(text))
    }

    @Test
    fun `comments are not allowed inside strings`() {
        val text = """{ "format": 1, "created": "a // b", "updated": "x", "files": [] }"""
        val snapshot = GroupJsonc.parseGroupSnapshot(text)
        assertEquals("a // b", snapshot?.created)
    }

    // ---- Lenient parsing --------------------------------------------------

    @Test
    fun `unknown fields are ignored`() {
        val text = """
            {
              "format": 1,
              "created": "2026-11-02T14:33:05+07:00",
              "updated": "2026-11-02T14:33:05+07:00",
              "device": "Pixel",
              "nested": { "a": [1, 2, 3] },
              "files": [
                { "name": "a.jpg", "confidence": 0.98 }
              ]
            }
        """.trimIndent()
        val snapshot = GroupJsonc.parseGroupSnapshot(text)
        assertEquals(listOf(GroupFileEntry("a.jpg", null, null)), snapshot?.files)
    }

    @Test
    fun `a higher format parses and passes through`() {
        val text = """
            {
              "format": 7,
              "created": "2026-11-02T14:33:05+07:00",
              "updated": "2026-11-02T14:33:05+07:00",
              "algorithm": "phash",
              "threshold": 10,
              "futureField": true,
              "files": [ { "name": "a.jpg" } ]
            }
        """.trimIndent()
        val snapshot = GroupJsonc.parseGroupSnapshot(text)
        assertNotNull(snapshot)
        assertEquals(7, snapshot!!.format)
        assertEquals("phash", snapshot.algorithm)

        val ledger = GroupJsonc.parseRejectionLedger("""{ "format": 7, "rejections": [] }""")
        assertEquals(7, ledger?.format)
    }

    @Test
    fun `a missing format is treated as the current one`() {
        val ledger = GroupJsonc.parseRejectionLedger("""{ "rejections": [] }""")
        assertEquals(GroupJsonc.FormatVersion, ledger?.format)
    }

    @Test
    fun `a missing list parses as empty`() {
        assertEquals(emptyList<GroupFileEntry>(), GroupJsonc.parseGroupSnapshot("{}")?.files)
        assertEquals(emptyList<RejectionEntry>(), GroupJsonc.parseRejectionLedger("{}")?.rejections)
        assertEquals(
            emptyList<GroupFileEntry>(),
            GroupJsonc.parseGroupSnapshot("""{ "files": [] }""")?.files,
        )
    }

    // ---- Structural failures ---------------------------------------------

    @Test
    fun `truncated text is rejected`() {
        val truncated = groupExample.substring(0, groupExample.length - 20)
        assertNull(GroupJsonc.parseGroupSnapshot(truncated))
        assertNull(GroupJsonc.parseRejectionLedger(truncated))
    }

    @Test
    fun `wrong root types and garbage are rejected`() {
        assertNull(GroupJsonc.parseGroupSnapshot("[]"))
        assertNull(GroupJsonc.parseGroupSnapshot("\"a string\""))
        assertNull(GroupJsonc.parseGroupSnapshot("42"))
        assertNull(GroupJsonc.parseGroupSnapshot("null"))
        assertNull(GroupJsonc.parseGroupSnapshot(""))
        assertNull(GroupJsonc.parseGroupSnapshot("not json at all"))
        assertNull(GroupJsonc.parseGroupSnapshot("{ \"format\": 1 } trailing"))
        assertNull(GroupJsonc.parseGroupSnapshot("{ \"format\": }"))
        assertNull(GroupJsonc.parseGroupSnapshot("{ 'format': 1 }"))
        assertNull(GroupJsonc.parseRejectionLedger("[1, 2, 3]"))
    }

    @Test
    fun `a list field of the wrong type is rejected`() {
        assertNull(GroupJsonc.parseGroupSnapshot("""{ "format": 1, "files": 5 }"""))
        assertNull(GroupJsonc.parseGroupSnapshot("""{ "format": 1, "files": null }"""))
        assertNull(GroupJsonc.parseRejectionLedger("""{ "format": 1, "rejections": {} }"""))
    }

    @Test
    fun `pathological nesting does not throw`() {
        val deep = "[".repeat(5000) + "]".repeat(5000)
        assertNull(GroupJsonc.parseGroupSnapshot(deep))
        val deepObject = "{\"a\":".repeat(5000) + "1" + "}".repeat(5000)
        assertNull(GroupJsonc.parseGroupSnapshot(deepObject))
    }

    // ---- Determinism & style ---------------------------------------------

    @Test
    fun `rendering is byte-identical across calls`() {
        val first = GroupJsonc.renderGroupSnapshot(fullSnapshot)
        val second = GroupJsonc.renderGroupSnapshot(fullSnapshot)
        assertEquals(first, second)

        val ledgerFirst = GroupJsonc.renderRejectionLedger(fullLedger)
        val ledgerSecond = GroupJsonc.renderRejectionLedger(fullLedger)
        assertEquals(ledgerFirst, ledgerSecond)
    }

    @Test
    fun `rendered files carry the spec header and single-line entries`() {
        val rendered = GroupJsonc.renderGroupSnapshot(fullSnapshot)
        assertTrue(rendered.contains("// Foto similarity-group snapshot — spec: docs/grouping-spec.md"))
        assertTrue(rendered.contains("\"format\": 1,"))
        assertTrue(
            rendered.contains(
                "    { \"name\": \"IMG_4821.jpg\", \"score\": 100, " +
                    "\"added\": \"2026-11-02T14:33:05+07:00\" }",
            ),
        )
        // 2-space object indent, 4-space list entries: the spec's shape.
        assertTrue(rendered.lines().contains("  \"files\": ["))

        val ledger = GroupJsonc.renderRejectionLedger(fullLedger)
        assertTrue(ledger.contains("// Foto rejection ledger — spec: docs/grouping-spec.md"))
        assertTrue(ledger.contains("\"bytes\": 4021180"))
    }

    // ---- Timestamps -------------------------------------------------------

    /** The spec pins full ISO-8601 with an explicit offset, seconds precision, no nanos. */
    @Test
    fun `now matches the pinned shape`() {
        val now = GroupTimestamps.now()
        assertTrue(
            "unexpected timestamp: $now",
            Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}[+-]\d{2}:\d{2}$""").matches(now),
        )
    }

    @Test
    fun `now round-trips through toEpochMillis`() {
        val before = System.currentTimeMillis()
        val parsed = GroupTimestamps.toEpochMillis(GroupTimestamps.now())
        val after = System.currentTimeMillis()
        assertNotNull(parsed)
        // Second precision: allow the whole window plus a second of slack.
        assertTrue(parsed!! in (before - 1_000)..(after + 1_000))
    }

    @Test
    fun `offsets, Z and local times all parse`() {
        assertEquals(
            1_789_912_400_000L,
            GroupTimestamps.toEpochMillis("2026-09-20T13:53:20+00:00"),
        )
        assertEquals(
            GroupTimestamps.toEpochMillis("2026-09-20T13:53:20+00:00"),
            GroupTimestamps.toEpochMillis("2026-09-20T13:53:20Z"),
        )
        assertNotNull(GroupTimestamps.toEpochMillis("2026-09-20T13:53:20"))
        assertNotNull(GroupTimestamps.toEpochMillis("2026-09-20"))
        assertNotNull(GroupTimestamps.toEpochMillis("2026-09-20T13:53:20.123+07:00"))
    }

    @Test
    fun `garbage timestamps return null`() {
        assertNull(GroupTimestamps.toEpochMillis(""))
        assertNull(GroupTimestamps.toEpochMillis("   "))
        assertNull(GroupTimestamps.toEpochMillis("yesterday"))
        assertNull(GroupTimestamps.toEpochMillis("2026-13-40T99:99:99"))
    }
}
