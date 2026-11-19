package fool.akza.foto.data.similarity

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The file-name pattern a "Rename & Group" pass applies.
 *
 * The pattern is a template with three placeholders, configured in
 * Settings → Similar photos. It is the *base name* only: every photo keeps its
 * own extension, so a group with mixed formats stays viewable.
 *
 * Template rather than free-form prefix because the two counters are what keep a
 * group together: `{group}` identifies the set and `{member}` makes each file in
 * it unique. `{member}` is therefore mandatory — without it every photo in a
 * group would be renamed to the same thing and the provider would start
 * appending " (1)", " (2)", which is exactly the state the action exists to
 * clean up.
 *
 * Pure (no `android.*`) so the formatting and validation are unit tested on the
 * JVM; this project ships no Robolectric.
 */
internal object DuplicateNaming {

    const val TokenDate = "{date}"
    const val TokenGroup = "{group}"
    const val TokenMember = "{member}"

    /** Placeholders the user can put in a format, in the order they're offered. */
    val Tokens = listOf(TokenDate, TokenGroup, TokenMember)

    /**
     * Neutral default. Deliberately not branded: the pattern is the user's, so
     * nothing here assumes an app-specific prefix.
     */
    const val DefaultFormat = "{date}_{group}_{member}"

    /** Presets offered in the format dialog, a starting point rather than a limit. */
    val Presets = listOf(
        DefaultFormat,
        "IMG_{date}_{group}_{member}",
        "{date}-{group}-{member}",
        "Duplicate_{date}_{group}_{member}",
    )

    /** Extension assumed when a file name carries none. */
    const val DefaultExtension = ".jpg"

    /** Longest pattern accepted, so a pasted wall of text can't become a file name. */
    const val MaxFormatLength = 48

    /** Characters no Android provider accepts in a display name. */
    private const val ForbiddenCharacters = "/\\:*?\"<>|"

    enum class FormatError {
        Empty,
        TooLong,
        MissingMember,
        UnknownToken,
        InvalidCharacters,
    }

    /** Null when [format] can be used; otherwise the first problem found. */
    fun validate(format: String): FormatError? {
        val trimmed = format.trim()
        return when {
            trimmed.isEmpty() -> FormatError.Empty
            trimmed.length > MaxFormatLength -> FormatError.TooLong
            trimmed.any { it in ForbiddenCharacters || it.code < 0x20 } ->
                FormatError.InvalidCharacters
            unknownToken(trimmed) != null -> FormatError.UnknownToken
            TokenMember !in trimmed -> FormatError.MissingMember
            else -> null
        }
    }

    /** The unrecognised `{...}` in [format], if any. */
    fun unknownToken(format: String): String? {
        var index = 0
        while (index < format.length) {
            val open = format.indexOf('{', index)
            if (open < 0) return null
            val close = format.indexOf('}', open)
            if (close < 0) {
                // An unclosed brace would become a literal "{" in the file name.
                return format.substring(open)
            }
            val token = format.substring(open, close + 1)
            if (token !in Tokens) return token
            index = close + 1
        }
        return null
    }

    /**
     * Formats the full file name for member [memberIndex] (1-based) of group
     * [groupIndex] (1-based), captured at [dateMillis].
     *
     * A format that fails [validate] falls back to [DefaultFormat] rather than
     * producing a broken name: the setting is validated on save, but a stored
     * value can still come from an older build.
     */
    fun groupName(
        format: String,
        dateMillis: Long,
        groupIndex: Int,
        memberIndex: Int,
        extension: String,
    ): String {
        val template = format.trim().takeIf { validate(it) == null } ?: DefaultFormat
        val base = template
            .replace(TokenDate, formatDate(dateMillis))
            .replace(TokenGroup, counter(groupIndex))
            .replace(TokenMember, counter(memberIndex))
        return base + normalizeExtension(extension)
    }

    /**
     * Preview shown in the format dialog and the rename dialog. Shows the first
     * member plus a hint of how many follow, because listing every generated name
     * for a 12-shot burst would drown the one thing the user has to check.
     */
    fun preview(
        format: String,
        dateMillis: Long,
        groupIndex: Int,
        memberCount: Int,
        extensions: List<String>,
    ): String {
        val first = groupName(
            format = format,
            dateMillis = dateMillis,
            groupIndex = groupIndex,
            memberIndex = 1,
            extension = extensions.firstOrNull() ?: DefaultExtension,
        )
        if (memberCount <= 1) return first
        val last = groupName(
            format = format,
            dateMillis = dateMillis,
            groupIndex = groupIndex,
            memberIndex = memberCount,
            extension = extensions.lastOrNull() ?: DefaultExtension,
        )
        return "$first  …  $last"
    }

    /**
     * Extension of [displayName] including the dot, or [DefaultExtension].
     *
     * Mirrors the split used by the rename dialog: the last dot only counts when
     * something sits on both sides of it, so `.hidden` and `IMG_0001.` keep no
     * extension instead of being truncated to an empty name.
     */
    fun extensionOf(displayName: String?): String {
        val name = displayName?.trim().orEmpty()
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot >= name.lastIndex) return DefaultExtension
        return name.substring(dot)
    }

    private fun counter(index: Int): String =
        index.coerceIn(1, 99).toString().padStart(2, '0')

    /** Lowercased, dot-prefixed, and length-capped so a weird name cannot leak. */
    private fun normalizeExtension(extension: String): String {
        val trimmed = extension.trim()
        if (trimmed.isEmpty()) return DefaultExtension
        val withDot = if (trimmed.startsWith('.')) trimmed else ".$trimmed"
        val body = withDot.substring(1).lowercase(Locale.ROOT)
        if (body.isEmpty() || body.length > 8 || !body.all { it.isLetterOrDigit() }) {
            return DefaultExtension
        }
        return ".$body"
    }

    private fun formatDate(dateMillis: Long): String {
        // SimpleDateFormat is java.text, not android.*, so this stays on the JVM
        // side of the fence and can be unit tested.
        val pattern = SimpleDateFormat("yyyyMMdd", Locale.US)
        return pattern.format(Date(if (dateMillis > 0L) dateMillis else 0L))
    }
}
