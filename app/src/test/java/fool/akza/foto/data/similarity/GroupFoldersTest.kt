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
}
