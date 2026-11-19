package fool.akza.foto.data.similarity

import java.util.Calendar
import java.util.GregorianCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * JVM tests for the "Rename & Group" name template. The pattern is configured by
 * the user and shown back as a preview, so both the substitution and the
 * validation rules are pinned here.
 */
class DuplicateNamingTest {

    private val format = DuplicateNaming.DefaultFormat

    /** Noon local time keeps the assertion independent of the test machine's zone. */
    private fun millis(year: Int, month: Int, day: Int): Long =
        GregorianCalendar(year, month - 1, day, 12, 0, 0).apply {
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun name(
        group: Int = 1,
        member: Int = 1,
        extension: String = ".jpg",
        date: Long = millis(2026, 11, 2),
        template: String = format,
    ) = DuplicateNaming.groupName(template, date, group, member, extension)

    // ---- Substitution -----------------------------------------------------

    @Test
    fun `default format produces date group and member`() {
        assertEquals("20261102_01_01.jpg", name())
    }

    @Test
    fun `counters are two digits so the names sort`() {
        assertEquals("20261102_02_12.jpg", name(group = 2, member = 12))
    }

    @Test
    fun `a custom prefix is honoured`() {
        assertEquals(
            "Holiday_20261102_03_04.jpg",
            name(group = 3, member = 4, template = "Holiday_{date}_{group}_{member}"),
        )
    }

    @Test
    fun `separators and order are the user's choice`() {
        assertEquals(
            "20261102-01-02.jpg",
            name(member = 2, template = "{date}-{group}-{member}"),
        )
        assertEquals(
            "02_01_20261102.jpg",
            name(member = 2, template = "{member}_{group}_{date}"),
        )
    }

    @Test
    fun `tokens are substituted everywhere they appear`() {
        assertEquals(
            "20261102_20261102_01_01.jpg",
            name(template = "{date}_{date}_{group}_{member}"),
        )
    }

    @Test
    fun `extension is preserved and lowercased`() {
        assertEquals("20261102_01_01.png", name(extension = ".PNG"))
        assertEquals("20261102_01_01.webp", name(extension = "webp"))
    }

    @Test
    fun `a missing or unusable extension falls back to jpg`() {
        assertEquals("20261102_01_01.jpg", name(extension = ""))
        assertEquals(
            "20261102_01_01.jpg",
            name(extension = ".this-is-not-an-extension"),
        )
    }

    @Test
    fun `zero or missing dates do not produce a year zero`() {
        val result = name(date = 0L)
        assertNotEquals("00000000_01_01.jpg", result)
        // Formatted from epoch 0 in the local zone, but always eight digits.
        assertEquals(8, result.substringBefore('_').length)
    }

    @Test
    fun `an invalid stored format falls back instead of producing a broken name`() {
        // A pattern saved by an older build (or edited into the prefs) must not
        // rename files to something with a stray brace in it.
        assertEquals("20261102_01_01.jpg", name(template = "oops"))
        assertEquals("20261102_01_01.jpg", name(template = ""))
        assertEquals("20261102_01_01.jpg", name(template = "{bogus}_{member}"))
    }

    // ---- Validation -------------------------------------------------------

    @Test
    fun `the default format is valid`() {
        assertNull(DuplicateNaming.validate(DuplicateNaming.DefaultFormat))
    }

    @Test
    fun `every preset is valid`() {
        DuplicateNaming.Presets.forEach { preset ->
            assertNull("preset $preset should be usable", DuplicateNaming.validate(preset))
        }
    }

    @Test
    fun `an empty format is rejected`() {
        assertEquals(DuplicateNaming.FormatError.Empty, DuplicateNaming.validate(""))
        assertEquals(DuplicateNaming.FormatError.Empty, DuplicateNaming.validate("   "))
    }

    @Test
    fun `a format without the member token is rejected`() {
        // Without it every photo in a group would get the same name and the
        // provider would start appending " (1)", which is the mess the action
        // exists to clean up.
        assertEquals(
            DuplicateNaming.FormatError.MissingMember,
            DuplicateNaming.validate("{date}_{group}"),
        )
    }

    @Test
    fun `an unknown token is rejected`() {
        assertEquals(
            DuplicateNaming.FormatError.UnknownToken,
            DuplicateNaming.validate("{album}_{member}"),
        )
        assertEquals(
            DuplicateNaming.FormatError.UnknownToken,
            DuplicateNaming.validate("{date}_{member"),
        )
    }

    @Test
    fun `path separators and provider-reserved characters are rejected`() {
        assertEquals(
            DuplicateNaming.FormatError.InvalidCharacters,
            DuplicateNaming.validate("a/b_{member}"),
        )
        assertEquals(
            DuplicateNaming.FormatError.InvalidCharacters,
            DuplicateNaming.validate("a:b_{member}"),
        )
        assertEquals(
            DuplicateNaming.FormatError.InvalidCharacters,
            DuplicateNaming.validate("a?b_{member}"),
        )
    }

    @Test
    fun `an over-long format is rejected`() {
        assertEquals(
            DuplicateNaming.FormatError.TooLong,
            DuplicateNaming.validate("x".repeat(DuplicateNaming.MaxFormatLength) + "_{member}"),
        )
    }

    @Test
    fun `the unknown token is reported so the dialog can name it`() {
        assertEquals("{album}", DuplicateNaming.unknownToken("{album}_{member}"))
        assertNull(DuplicateNaming.unknownToken("{date}_{group}_{member}"))
        assertNull(DuplicateNaming.unknownToken("plain_{member}"))
    }

    // ---- Preview ----------------------------------------------------------

    @Test
    fun `preview shows the first and last member`() {
        val preview = DuplicateNaming.preview(
            format = format,
            dateMillis = millis(2026, 11, 2),
            groupIndex = 3,
            memberCount = 4,
            extensions = listOf(".jpg", ".jpg"),
        )
        assertEquals("20261102_03_01.jpg  …  20261102_03_04.jpg", preview)
    }

    @Test
    fun `preview of a single member is just the name`() {
        val preview = DuplicateNaming.preview(
            format = format,
            dateMillis = millis(2026, 11, 2),
            groupIndex = 1,
            memberCount = 1,
            extensions = listOf(".png"),
        )
        assertEquals("20261102_01_01.png", preview)
    }

    // ---- Extension extraction --------------------------------------------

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
