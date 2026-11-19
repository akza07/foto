package fool.akza.foto.data.similarity

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The predefined file name a duplicate group is renamed to.
 *
 * Fixed on purpose: the point of the action is to tidy a group under one
 * predictable pattern without the user typing anything, so there is no template
 * editor and no per-group prompt for a name — the dialog only previews what the
 * result will be.
 *
 * Shape: `Foto_<yyyyMMdd>_<group>_<member>.<ext>`
 *
 * - `Foto` marks the file as one the app organised, so it is recognisable in
 *   other apps and in a file manager.
 * - `yyyyMMdd` is the capture date taken from the group's best member (falling
 *   back to its date added), which keeps a group together chronologically
 *   instead of scattering it.
 * - `group` and `member` are 2-digit counters, so the names sort the way the
 *   group is displayed.
 *
 * Two different groups on the same day collide only if they share both counters
 * in the same batch, which the per-batch numbering makes impossible; a collision
 * with an older batch is resolved by the provider, exactly like any other
 * duplicate name.
 */
internal object DuplicateNaming {

    /** Leading token that marks an app-organised duplicate group. */
    const val PREFIX = "Foto"

    /** Extension assumed when a file name carries none. */
    const val DefaultExtension = ".jpg"

    /**
     * Formats the full file name for member [memberIndex] (1-based) of group
     * [groupIndex] (1-based), captured at [dateMillis].
     */
    fun groupName(
        dateMillis: Long,
        groupIndex: Int,
        memberIndex: Int,
        extension: String,
    ): String {
        val stamp = formatDate(dateMillis)
        val group = groupIndex.coerceIn(1, 99).toString().padStart(2, '0')
        val member = memberIndex.coerceIn(1, 99).toString().padStart(2, '0')
        val suffix = normalizeExtension(extension)
        return "${PREFIX}_${stamp}_${group}_${member}$suffix"
    }

    /**
     * Preview shown in the rename dialog. Shows the first member plus a hint of
     * how many follow, because listing every generated name for a 12-shot burst
     * would drown the one thing the user has to check.
     */
    fun preview(
        dateMillis: Long,
        groupIndex: Int,
        memberCount: Int,
        extensions: List<String>,
    ): String {
        val first = groupName(
            dateMillis = dateMillis,
            groupIndex = groupIndex,
            memberIndex = 1,
            extension = extensions.firstOrNull() ?: DefaultExtension,
        )
        if (memberCount <= 1) return first
        val last = groupName(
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
        // SimpleDateFormat is java.text, not android.*, so this stays on the
        // JVM side of the fence and can be unit tested.
        val pattern = SimpleDateFormat("yyyyMMdd", Locale.US)
        return pattern.format(Date(if (dateMillis > 0L) dateMillis else 0L))
    }
}
