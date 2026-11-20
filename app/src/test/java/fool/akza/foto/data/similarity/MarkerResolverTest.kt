package fool.akza.foto.data.similarity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * JVM tests for the nearest-marker rule that makes `.foto_grouping.jsonc`
 * authoritative: a file belongs to the closest ancestor directory carrying the
 * marker, and relative paths inside a group are derived per path component.
 *
 * The tree below is the shape the app actually sees (an absolute volume path),
 * kept synthetic so the tests do not depend on a device:
 *
 * ```
 * /storage/emulated/0
 * ├── DCIM/Camera                      (unmarked)
 * └── Pictures
 *     ├── Group-1                     (marked)
 *     │   ├── IMG_1.jpg
 *     │   └── sub
 *     │       ├── IMG_2.jpg
 *     │       └── Inner               (marked)
 *     │           └── IMG_3.jpg
 *     └── Group-2                     (marked)
 *         └── IMG_4.jpg
 * ```
 */
class MarkerResolverTest {

    private val pictures = "/storage/emulated/0/Pictures"
    private val camera = "/storage/emulated/0/DCIM/Camera"
    private val group1 = "$pictures/Group-1"
    private val inner = "$group1/sub/Inner"
    private val group2 = "$pictures/Group-2"

    // ---- Nearest marker ---------------------------------------------------

    @Test
    fun `the file's own directory wins over a marker nearer the root`() {
        val marked = setOf(pictures, group1)

        assertEquals(group1, MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", marked))
    }

    @Test
    fun `a nested marker owns its own subtree`() {
        val marked = setOf(group1, inner)

        // Below the inner marker the outer one is irrelevant…
        assertEquals(inner, MarkerResolver.nearestMarkedDir("$inner/IMG_3.jpg", marked))
        // …while the rest of the outer group still belongs to it.
        assertEquals(group1, MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", marked))
    }

    @Test
    fun `a marker several levels up is found`() {
        assertEquals(
            group1,
            MarkerResolver.nearestMarkedDir("$group1/sub/deeper/x.jpg", setOf(group1)),
        )
    }

    @Test
    fun `no marker anywhere resolves to null`() {
        assertNull(MarkerResolver.nearestMarkedDir("$camera/IMG_9.jpg", emptySet()))
        assertNull(
            MarkerResolver.nearestMarkedDir(
                "$camera/IMG_9.jpg",
                setOf(group1, group2, inner),
            ),
        )
    }

    @Test
    fun `the nearest of three stacked markers wins`() {
        val deep = "$group1/sub/deeper"
        val deeper = "$deep/most"
        val marked = setOf(pictures, group1, deep, deeper)

        assertEquals(deeper, MarkerResolver.nearestMarkedDir("$deeper/x.jpg", marked))
        assertEquals(deep, MarkerResolver.nearestMarkedDir("$deep/x.jpg", marked))
        assertEquals(group1, MarkerResolver.nearestMarkedDir("$group1/sub/x.jpg", marked))
        assertEquals(pictures, MarkerResolver.nearestMarkedDir("$pictures/x.jpg", marked))
    }

    @Test
    fun `the file itself is never a candidate`() {
        // Only directories can own a group; a marked *file* path must not match.
        assertNull(MarkerResolver.nearestMarkedDir("$group2/IMG_4.jpg", setOf("$group2/IMG_4.jpg")))
    }

    @Test
    fun `a marker below the file does not own it`() {
        // Resolution walks upward only: a marked child directory of the file's
        // own directory is not an ancestor of the file.
        assertNull(MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", setOf("$group1/nested")))
    }

    @Test
    fun `a sibling group's marker does not leak across directories`() {
        assertEquals(group2, MarkerResolver.nearestMarkedDir("$group2/IMG_4.jpg", setOf(group1, group2)))
        assertNull(MarkerResolver.nearestMarkedDir("$pictures/loose.jpg", setOf(group1, group2)))
    }

    @Test
    fun `a relative path resolves against relative markers`() {
        // Some callers key rows by the canonical dir path, which has no volume
        // prefix: "Pictures/Group-1".
        assertEquals(
            "Pictures/Group-1",
            MarkerResolver.nearestMarkedDir("Pictures/Group-1/IMG_1.jpg", setOf("Pictures/Group-1")),
        )
    }

    @Test
    fun `an absolute and a relative spelling never mix`() {
        val marked = setOf("storage/emulated/0/Pictures/Group-1")

        assertNull(MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", marked))
    }

    // ---- Normalization ----------------------------------------------------

    @Test
    fun `trailing slashes on marked dirs are ignored`() {
        val marked = setOf("$group1/")

        assertEquals(group1, MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", marked))
    }

    @Test
    fun `duplicate separators are ignored on both sides`() {
        val marked = setOf("//storage//emulated//0//Pictures//Group-1//")

        assertEquals(
            group1,
            MarkerResolver.nearestMarkedDir("/storage/emulated/0//Pictures/Group-1/x.jpg", marked),
        )
    }

    @Test
    fun `the result is the normalized marked dir, not the stored spelling`() {
        val marked = setOf("$group1///")

        // Callers use the result as a registry key, so it must be canonical.
        assertEquals(group1, MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", marked))
    }

    @Test
    fun `an empty file path resolves to null`() {
        assertNull(MarkerResolver.nearestMarkedDir("", setOf(group1)))
    }

    // ---- relativeTo: success ----------------------------------------------

    @Test
    fun `a direct child is relative to its directory`() {
        assertEquals("IMG_1.jpg", MarkerResolver.relativeTo("$group1/IMG_1.jpg", group1))
    }

    @Test
    fun `a nested child keeps its sub-path`() {
        assertEquals(
            "sub/deeper/IMG_2.jpg",
            MarkerResolver.relativeTo("$group1/sub/deeper/IMG_2.jpg", group1),
        )
    }

    @Test
    fun `relativeTo ignores a trailing slash on the directory`() {
        assertEquals("IMG_1.jpg", MarkerResolver.relativeTo("$group1/IMG_1.jpg", "$group1/"))
    }

    @Test
    fun `relativeTo normalizes duplicate separators`() {
        assertEquals(
            "sub/IMG_2.jpg",
            MarkerResolver.relativeTo("/storage//emulated/0/Pictures//Group-1//sub//IMG_2.jpg", group1),
        )
    }

    @Test
    fun `relativeTo works on relative paths`() {
        assertEquals("c.jpg", MarkerResolver.relativeTo("Pictures/Group-1/c.jpg", "Pictures/Group-1"))
    }

    @Test
    fun `everything is relative to the root`() {
        assertEquals(
            "storage/emulated/0/Pictures/Group-1/IMG_1.jpg",
            MarkerResolver.relativeTo("$group1/IMG_1.jpg", "/"),
        )
    }

    // ---- relativeTo: boundaries -------------------------------------------

    @Test
    fun `a sibling directory sharing a prefix is not under the directory`() {
        // "A/B2" is not below "A/B" even though the strings share a prefix.
        assertNull(MarkerResolver.relativeTo("$pictures/Group-12/IMG_1.jpg", group1))
        assertNull(MarkerResolver.relativeTo("$pictures/Group-1x/IMG_1.jpg", group1))
    }

    @Test
    fun `a directory is not relative to itself`() {
        assertNull(MarkerResolver.relativeTo(group1, group1))
        // …with or without the trailing slash.
        assertNull(MarkerResolver.relativeTo("$group1/", group1))
    }

    @Test
    fun `a file above the directory is not under it`() {
        assertNull(MarkerResolver.relativeTo("$pictures/IMG_1.jpg", group1))
    }

    @Test
    fun `empty inputs have no relative path`() {
        assertNull(MarkerResolver.relativeTo("", group1))
        assertNull(MarkerResolver.relativeTo("$group1/IMG_1.jpg", ""))
    }

    @Test
    fun `an absolute file is not under a relative directory`() {
        assertNull(MarkerResolver.relativeTo("$group1/IMG_1.jpg", "storage/emulated/0/Pictures/Group-1"))
    }

    @Test
    fun `matching is case-sensitive`() {
        assertNull(MarkerResolver.relativeTo("$group1/IMG_1.jpg", group1.lowercase()))
        assertNull(MarkerResolver.nearestMarkedDir("$group1/IMG_1.jpg", setOf(group1.lowercase())))
    }

    @Test
    fun `directory semantics include the directory itself`() {
        // The resolver's directory entry point must consider the passed path
        // first — callers hold a photo's directory, not its file path.
        assertEquals(group1, MarkerResolver.nearestMarkedDirOf(group1, setOf(group1)))
    }

    @Test
    fun `directory semantics walk upward past an unmarked dir`() {
        assertEquals(
            group1,
            MarkerResolver.nearestMarkedDirOf("$group1/sub", setOf(group1)),
        )
    }

    @Test
    fun `file semantics never resolve to the file itself`() {
        // A path passed to the file entry point keeps its original meaning:
        // the last component is a file name, never a marked directory.
        assertNull(MarkerResolver.nearestMarkedDir(group1, setOf(group1)))
    }

    @Test
    fun `directory semantics respect nearest-wins`() {
        val nested = "$group1/nested"
        assertEquals(
            nested,
            MarkerResolver.nearestMarkedDirOf("$nested/deep/x.jpg", setOf(group1, nested)),
        )
    }
}
