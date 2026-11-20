package fool.akza.foto.data.similarity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * JVM tests for the duplicate-group folder naming: "<prefix>-N" (e.g.
 * "Group-1"). The prefix is a setting configured by the user and previewed
 * live before it is saved, so both the naming and the validation rules are
 * pinned here.
 */
class GroupFoldersTest {

    // ---- Folder name ------------------------------------------------------

    @Test
    fun `the default prefix numbers from one`() {
        assertEquals("Group-1", GroupFolders.folderName(GroupFolders.DefaultPrefix, 1))
    }

    @Test
    fun `a custom prefix is honoured`() {
        assertEquals("Duplicates-7", GroupFolders.folderName("Duplicates", 7))
    }

    // ---- Validation -------------------------------------------------------

    @Test
    fun `the default prefix is valid`() {
        assertNull(GroupFolders.validate(GroupFolders.DefaultPrefix))
    }

    @Test
    fun `an empty prefix is rejected`() {
        assertEquals(GroupFolders.PrefixError.BLANK, GroupFolders.validate(""))
        assertEquals(GroupFolders.PrefixError.BLANK, GroupFolders.validate("   "))
    }

    @Test
    fun `path separators are rejected`() {
        assertEquals(GroupFolders.PrefixError.SEPARATOR, GroupFolders.validate("a/b"))
        assertEquals(GroupFolders.PrefixError.SEPARATOR, GroupFolders.validate("a\\b"))
    }

    @Test
    fun `a dot-prefixed name is rejected as hidden`() {
        // Several providers treat dot-names as hidden, so such a folder would
        // vanish from view in ways the numbering cannot account for.
        assertEquals(GroupFolders.PrefixError.HIDDEN, GroupFolders.validate(".stash"))
        // Leading blanks never smuggle a dot in either.
        assertEquals(GroupFolders.PrefixError.HIDDEN, GroupFolders.validate(" .stash"))
    }

    @Test
    fun `an over-long prefix is rejected`() {
        // MaxPrefixLength is 40, and the dialog's own message states that bound.
        assertNull(GroupFolders.validate("x".repeat(40)))
        assertEquals(GroupFolders.PrefixError.TOO_LONG, GroupFolders.validate("x".repeat(41)))
    }

    // ---- Numbering --------------------------------------------------------

    @Test
    fun `the number is read back from a folder name`() {
        assertEquals(1, GroupFolders.folderNumber("Group-1", "Group"))
        assertEquals(12, GroupFolders.folderNumber("Group-12", "Group"))
    }

    @Test
    fun `leading zeros still parse`() {
        assertEquals(7, GroupFolders.folderNumber("Group-007", "Group"))
    }

    @Test
    fun `the prefix match is case-insensitive`() {
        // Renaming the case of an existing folder must never fork the numbering.
        assertEquals(2, GroupFolders.folderNumber("group-2", "Group"))
        assertEquals(3, GroupFolders.folderNumber("GROUP-3", "Group"))
    }

    @Test
    fun `a name that is not prefix dash number is not a group folder`() {
        assertNull(GroupFolders.folderNumber("Holiday", "Group"))
        // The prefix must be the whole first segment…
        assertNull(GroupFolders.folderNumber("Groupies-1", "Group"))
        // …joined by a dash…
        assertNull(GroupFolders.folderNumber("Group 1", "Group"))
        // …to digits.
        assertNull(GroupFolders.folderNumber("Group-x", "Group"))
        assertNull(GroupFolders.folderNumber("Group-", "Group"))
    }

    @Test
    fun `only the leading digits after the dash count`() {
        // A near-miss name (typed by hand, say) still claims its number, so the
        // next free one can only move further away — it never collides.
        assertEquals(3, GroupFolders.folderNumber("Group-3x", "Group"))
    }

    @Test
    fun `a taken numbered name advances the number`() {
        val names = GroupFolders.collisionCandidates("Group-1", "Group", setOf("Group-1"))
        assertEquals("Group-2", names.first())
        assertEquals("Group-3", names[1])
    }

    @Test
    fun `candidates skip every taken number`() {
        val names = GroupFolders.collisionCandidates(
            "Group-1",
            "Group",
            setOf("Group-1", "Group-2", "Group-4"),
        )
        assertEquals(listOf("Group-3", "Group-5", "Group-6"), names.take(3))
    }

    @Test
    fun `a custom name falls back to copy suffixes`() {
        val names = GroupFolders.collisionCandidates("Trip", "Group", setOf("Trip"))
        assertEquals("Trip (1)", names.first())
        assertEquals("Trip (2)", names[1])
    }

    @Test
    fun `a numbered name that is not the prefix is custom`() {
        // "Foo-1" typed with prefix "Group" must not silently become "Foo-2".
        val names = GroupFolders.collisionCandidates("Foo-1", "Group", setOf("Foo-1"))
        assertEquals("Foo-1 (1)", names.first())
    }

    @Test
    fun `candidates respect the limit`() {
        val names = GroupFolders.collisionCandidates("Group-1", "Group", setOf("Group-1"), limit = 2)
        assertEquals(listOf("Group-2", "Group-3"), names)
    }
}
