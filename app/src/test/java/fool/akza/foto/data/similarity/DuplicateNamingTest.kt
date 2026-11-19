package fool.akza.foto.data.similarity

import java.util.Calendar
import java.util.GregorianCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * JVM tests for the predefined duplicate name. The format is the contract the
 * user sees in the rename dialog, so it is pinned rather than left to drift.
 */
class DuplicateNamingTest {

    /** Noon local time keeps the assertion independent of the test machine's zone. */
    private fun millis(year: Int, month: Int, day: Int): Long =
        GregorianCalendar(year, month - 1, day, 12, 0, 0).apply {
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `name follows the predefined pattern`() {
        assertEquals(
            "Foto_20261102_01_01.jpg",
            DuplicateNaming.groupName(
                dateMillis = millis(2026, 11, 2),
                groupIndex = 1,
                memberIndex = 1,
                extension = ".jpg",
            ),
        )
    }

    @Test
    fun `counters are two digits so the names sort`() {
        val second = DuplicateNaming.groupName(millis(2026, 11, 2), 2, 12, ".jpg")
        assertEquals("Foto_20261102_02_12.jpg", second)
    }

    @Test
    fun `extension is preserved and lowercased`() {
        assertEquals(
            "Foto_20261102_01_01.png",
            DuplicateNaming.groupName(millis(2026, 11, 2), 1, 1, ".PNG"),
        )
        assertEquals(
            "Foto_20261102_01_01.webp",
            DuplicateNaming.groupName(millis(2026, 11, 2), 1, 1, "webp"),
        )
    }

    @Test
    fun `a missing or unusable extension falls back to jpg`() {
        assertEquals(
            "Foto_20261102_01_01.jpg",
            DuplicateNaming.groupName(millis(2026, 11, 2), 1, 1, ""),
        )
        assertEquals(
            "Foto_20261102_01_01.jpg",
            DuplicateNaming.groupName(millis(2026, 11, 2), 1, 1, ".this-is-not-an-extension"),
        )
    }

    @Test
    fun `zero or missing dates do not produce a year zero`() {
        // dateTaken is 0 when the provider has none; that must not silently
        // become an unparseable name.
        val name = DuplicateNaming.groupName(0L, 1, 1, ".jpg")
        assertEquals(true, name.startsWith("Foto_"))
        assertNotEquals("Foto_00000000_01_01.jpg", name)
    }

    @Test
    fun `preview shows the first and last member`() {
        val preview = DuplicateNaming.preview(
            dateMillis = millis(2026, 11, 2),
            groupIndex = 3,
            memberCount = 4,
            extensions = listOf(".jpg", ".jpg"),
        )
        assertEquals("Foto_20261102_03_01.jpg  …  Foto_20261102_03_04.jpg", preview)
    }

    @Test
    fun `preview of a single member is just the name`() {
        val preview = DuplicateNaming.preview(
            dateMillis = millis(2026, 11, 2),
            groupIndex = 1,
            memberCount = 1,
            extensions = listOf(".png"),
        )
        assertEquals("Foto_20261102_01_01.png", preview)
    }

    @Test
    fun `extension is taken from the last dot only`() {
        assertEquals(".jpg", DuplicateNaming.extensionOf("IMG.2026.photo.jpg"))
        assertEquals(".jpg", DuplicateNaming.extensionOf("photo.jpg"))
    }

    @Test
    fun `a name with no usable extension gets the default`() {
        assertEquals(DuplicateNaming.DefaultExtension, DuplicateNaming.extensionOf(null))
        assertEquals(DuplicateNaming.DefaultExtension, DuplicateNaming.extensionOf(""))
        // Matches the rename dialog: a leading dot is part of a hidden name, and
        // a trailing dot is not an extension.
        assertEquals(DuplicateNaming.DefaultExtension, DuplicateNaming.extensionOf(".hidden"))
        assertEquals(DuplicateNaming.DefaultExtension, DuplicateNaming.extensionOf("photo."))
    }
}
