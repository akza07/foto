package fool.akza.foto.data.similarity

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The two filesystem-backed grouping files: `.foto_grouping.jsonc` (a group's
 * snapshot) and `.foto_rejections.jsonc` (a granted tree's verdict ledger).
 * The contract is `docs/grouping-spec.md`; `docs/similarity-grouping.md` covers
 * how Foto uses the files.
 *
 * Pure Kotlin on purpose. The data layer, the sync engine and JVM unit tests
 * all read and write these files, and none of them should need a Context —
 * `org.json` is Android-only and cannot handle the comment dialect anyway, so
 * a small parser lives here instead of a dependency.
 *
 * Dialect, pinned by the external spec (`docs/grouping-spec.md`): `//` line
 * comments and trailing commas are the only relaxations. Block comments are
 * deliberately rejected: the files are rewritten wholesale by this app, so a
 * second comment form would only be a second thing to get wrong.
 */
data class GroupFileEntry(val name: String, val score: Int?, val added: String?)

data class GroupSnapshot(
    val format: Int,
    val created: String,
    val updated: String,
    val algorithm: String?,   // "phash" | "dhash" | "ahash" | "whash"
    val threshold: Int?,
    val best: String?,
    val files: List<GroupFileEntry>,
)

data class RejectionEntry(
    val path: String,
    val phash: String?,   // hex string, e.g. "9e1ac73b55f0e2d1"
    val bytes: Long?,
    val reason: String,   // "not_similar" | "kept"
    val rejected: String,
)

data class RejectionLedger(val format: Int, val rejections: List<RejectionEntry>)

object GroupJsonc {

    const val MarkerFileName = ".foto_grouping.jsonc"
    const val LedgerFileName = ".foto_rejections.jsonc"
    const val FormatVersion = 1

    /** Comments on inline fields line up at this column, as in the spec. */
    private const val CommentColumn = 33

    private const val GroupHeader =
        "  // Foto similarity-group snapshot — spec: docs/grouping-spec.md\n" +
            "  // Membership = the files under this directory, recursively.\n" +
            "  // Nearest marker wins: a nested .foto_grouping.jsonc owns its subtree.\n"

    private const val FilesHeader =
        "    // name = path relative to this folder; score = similarity vs the best\n" +
            "    // copy, at the time the file was added.\n"

    private const val LedgerHeader =
        "  // Foto rejection ledger — spec: docs/grouping-spec.md\n" +
            "  // Paths are relative to this tree's root. phash + bytes are the stable\n" +
            "  // fallback identity when a file has been moved or renamed.\n"

    /**
     * Deterministic: the field order is the model's order, lists render in
     * list order, and no map is ever iterated. Sync re-renders these files on
     * every pass, so a stable byte-level result keeps diffs meaningful and
     * lets a caller skip a write when the content already matches.
     */
    fun renderGroupSnapshot(snapshot: GroupSnapshot): String = buildString {
        append("{\n")
        append(GroupHeader)
        append("  \"format\": ").append(snapshot.format).append(",\n")
        append("  \"created\": ").append(quote(snapshot.created)).append(",\n")
        append("  \"updated\": ").append(quote(snapshot.updated)).append(",\n")
        snapshot.algorithm?.let {
            append(withComment("  \"algorithm\": ${quote(it)},", "// phash | dhash | ahash | whash"))
        }
        snapshot.threshold?.let {
            append(withComment("  \"threshold\": $it,", "// max hamming distance used at creation"))
        }
        snapshot.best?.let { append("  \"best\": ").append(quote(it)).append(",\n") }
        append("  \"files\": [\n")
        append(FilesHeader)
        snapshot.files.forEachIndexed { index, entry ->
            append("    ").append(renderFileEntry(entry))
            if (index < snapshot.files.lastIndex) append(',')
            append('\n')
        }
        append("  ]\n")
        append("}\n")
    }

    /**
     * Lenient by design: adoption of externally written markers is by
     * existence, so a marker from a newer format must still yield every field
     * this version knows. Null is reserved for text that is not a JSONC object
     * with the right shapes.
     */
    fun parseGroupSnapshot(text: String): GroupSnapshot? {
        val fields = objectFields(text) ?: return null
        val filesValue = fields["files"]
        if (filesValue != null && filesValue !is JsonValue.Arr) return null
        val files = (filesValue as? JsonValue.Arr)?.items.orEmpty().mapNotNull { item ->
            val file = (item as? JsonValue.Obj)?.fields ?: return@mapNotNull null
            // A nameless entry carries no identity, so it cannot be a member.
            val name = (file["name"] as? JsonValue.Str)?.value ?: return@mapNotNull null
            GroupFileEntry(
                name = name,
                score = file["score"].asInt(),
                added = (file["added"] as? JsonValue.Str)?.value,
            )
        }
        return GroupSnapshot(
            format = fields["format"].asInt() ?: FormatVersion,
            created = (fields["created"] as? JsonValue.Str)?.value.orEmpty(),
            updated = (fields["updated"] as? JsonValue.Str)?.value.orEmpty(),
            algorithm = (fields["algorithm"] as? JsonValue.Str)?.value,
            threshold = fields["threshold"].asInt(),
            best = (fields["best"] as? JsonValue.Str)?.value,
            files = files,
        )
    }

    fun renderRejectionLedger(ledger: RejectionLedger): String = buildString {
        append("{\n")
        append(LedgerHeader)
        append("  \"format\": ").append(ledger.format).append(",\n")
        append("  \"rejections\": [\n")
        ledger.rejections.forEachIndexed { index, entry ->
            append("    ").append(renderRejectionEntry(entry))
            if (index < ledger.rejections.lastIndex) append(',')
            append('\n')
        }
        append("  ]\n")
        append("}\n")
    }

    fun parseRejectionLedger(text: String): RejectionLedger? {
        val fields = objectFields(text) ?: return null
        val rejectionsValue = fields["rejections"]
        if (rejectionsValue != null && rejectionsValue !is JsonValue.Arr) return null
        val rejections = (rejectionsValue as? JsonValue.Arr)?.items.orEmpty().mapNotNull { item ->
            val entry = (item as? JsonValue.Obj)?.fields ?: return@mapNotNull null
            // The relative path is the primary identity; without it the row
            // could never suppress anything.
            val path = (entry["path"] as? JsonValue.Str)?.value ?: return@mapNotNull null
            RejectionEntry(
                path = path,
                phash = (entry["phash"] as? JsonValue.Str)?.value,
                bytes = entry["bytes"].asLong(),
                reason = (entry["reason"] as? JsonValue.Str)?.value.orEmpty(),
                rejected = (entry["rejected"] as? JsonValue.Str)?.value.orEmpty(),
            )
        }
        return RejectionLedger(
            format = fields["format"].asInt() ?: FormatVersion,
            rejections = rejections,
        )
    }

    // -----------------------------------------------------------------------
    // Rendering helpers

    private fun renderFileEntry(entry: GroupFileEntry): String = buildString {
        append("{ \"name\": ").append(quote(entry.name))
        entry.score?.let { append(", \"score\": ").append(it) }
        entry.added?.let { append(", \"added\": ").append(quote(it)) }
        append(" }")
    }

    private fun renderRejectionEntry(entry: RejectionEntry): String = buildString {
        append("{ \"path\": ").append(quote(entry.path))
        entry.phash?.let { append(", \"phash\": ").append(quote(it)) }
        entry.bytes?.let { append(", \"bytes\": ").append(it) }
        append(", \"reason\": ").append(quote(entry.reason))
        append(", \"rejected\": ").append(quote(entry.rejected))
        append(" }")
    }

    private fun withComment(content: String, comment: String): String =
        content.padEnd(maxOf(CommentColumn, content.length + 1)) + comment + '\n'

    /** Standard JSON escapes; everything printable is written as UTF-8. */
    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch < ' ') {
                    append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    // -----------------------------------------------------------------------
    // Parsing helpers

    /** Root object's fields, or null when the text is not a parseable object. */
    private fun objectFields(text: String): Map<String, JsonValue>? {
        val root = runCatching { JsoncReader(text).document() }.getOrNull() ?: return null
        return (root as? JsonValue.Obj)?.fields
    }

    private fun JsonValue?.asInt(): Int? {
        val raw = (this as? JsonValue.Num)?.raw ?: return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }

    private fun JsonValue?.asLong(): Long? {
        val raw = (this as? JsonValue.Num)?.raw ?: return null
        return raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
    }
}

/**
 * ISO-8601 timestamps with an explicit offset everywhere — the spec's choice,
 * so a snapshot stays unambiguous when a folder is copied between devices.
 */
object GroupTimestamps {

    // "xxx" (not "XXX") always prints a numeric offset, so UTC renders as
    // "+00:00" instead of "Z" and every timestamp matches one shape.
    private val Output = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")

    fun now(): String = OffsetDateTime.now(ZoneId.systemDefault()).withNano(0).format(Output)

    /**
     * Lenient on input: offsets, "Z", fractional seconds, and bare local
     * times/dates (read in the device's zone) all resolve. Externally edited
     * markers are not worth failing a sync over.
     */
    fun toEpochMillis(text: String): Long? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        runCatching { OffsetDateTime.parse(trimmed).toInstant() }
            .getOrNull()?.let { return it.toEpochMilli() }
        runCatching { Instant.parse(trimmed) }
            .getOrNull()?.let { return it.toEpochMilli() }
        runCatching { LocalDateTime.parse(trimmed).atZone(ZoneId.systemDefault()) }
            .getOrNull()?.let { return it.toInstant().toEpochMilli() }
        return runCatching {
            LocalDate.parse(trimmed).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
    }
}

// ---------------------------------------------------------------------------
// Minimal JSONC value model + parser
//
// Values are kept as written (numbers keep their raw text) so parsing never
// loses integer precision for `bytes` and so rendering round-trips exactly.

/** Guards against a pathological file blowing the parse stack. */
private const val MaxDepth = 64

private sealed interface JsonValue {
    class Obj(val fields: Map<String, JsonValue>) : JsonValue
    class Arr(val items: List<JsonValue>) : JsonValue
    class Str(val value: String) : JsonValue
    class Num(val raw: String) : JsonValue
    class Bool(val value: Boolean) : JsonValue
    object Null : JsonValue
}

private class JsoncParseException : Exception()

/**
 * Recursive-descent reader for the pinned dialect. Anything outside it —
 * block comments included — raises [JsoncParseException], which callers turn
 * into "this file is not ours".
 */
private class JsoncReader(private val text: String) {

    private var index = 0

    fun document(): JsonValue {
        val value = value(0)
        skipIgnored()
        // Trailing garbage means the file is broken, not merely unfamiliar.
        if (index != text.length) fail()
        return value
    }

    private fun skipIgnored() {
        while (index < text.length) {
            when (text[index]) {
                ' ', '\t', '\n', '\r' -> index++
                '/' -> if (index + 1 < text.length && text[index + 1] == '/') {
                    while (index < text.length && text[index] != '\n') index++
                } else {
                    return // "/*" and a stray "/" are both outside the dialect.
                }
                else -> return
            }
        }
    }

    private fun value(depth: Int): JsonValue {
        if (depth > MaxDepth) fail()
        skipIgnored()
        if (index >= text.length) fail()
        return when (val ch = text[index]) {
            '{' -> obj(depth + 1)
            '[' -> arr(depth + 1)
            '"' -> JsonValue.Str(string())
            't' -> literal("true", JsonValue.Bool(true))
            'f' -> literal("false", JsonValue.Bool(false))
            'n' -> literal("null", JsonValue.Null)
            else -> if (ch == '-' || ch.isDigit()) number() else fail()
        }
    }

    private fun obj(depth: Int): JsonValue.Obj {
        index++ // '{'
        val fields = LinkedHashMap<String, JsonValue>()
        skipIgnored()
        if (peek() == '}') {
            index++
            return JsonValue.Obj(fields)
        }
        while (true) {
            skipIgnored()
            if (peek() != '"') fail()
            val key = string()
            skipIgnored()
            if (peek() != ':') fail()
            index++
            fields[key] = value(depth)
            skipIgnored()
            when (peek()) {
                ',' -> {
                    index++
                    skipIgnored()
                    // Trailing comma: legal here, per the pinned dialect.
                    if (peek() == '}') {
                        index++
                        return JsonValue.Obj(fields)
                    }
                }
                '}' -> {
                    index++
                    return JsonValue.Obj(fields)
                }
                else -> fail()
            }
        }
    }

    private fun arr(depth: Int): JsonValue.Arr {
        index++ // '['
        val items = ArrayList<JsonValue>(4)
        skipIgnored()
        if (peek() == ']') {
            index++
            return JsonValue.Arr(items)
        }
        while (true) {
            skipIgnored()
            if (peek() == ']') {
                // Only reachable after a comma consumed below.
                index++
                return JsonValue.Arr(items)
            }
            items += value(depth)
            skipIgnored()
            when (peek()) {
                ',' -> index++
                ']' -> {
                    index++
                    return JsonValue.Arr(items)
                }
                else -> fail()
            }
        }
    }

    private fun string(): String {
        index++ // opening quote
        val out = StringBuilder()
        while (true) {
            if (index >= text.length) fail()
            when (val ch = text[index++]) {
                '"' -> return out.toString()
                '\\' -> {
                    if (index >= text.length) fail()
                    when (val escaped = text[index++]) {
                        '"', '\\', '/' -> out.append(escaped)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (index + 4 > text.length) fail()
                            val code = text.substring(index, index + 4).toIntOrNull(16) ?: fail()
                            index += 4
                            out.append(code.toChar())
                        }
                        else -> fail()
                    }
                }
                // Raw control characters are not legal JSON, and accepting
                // them would let a broken renderer silently ship.
                else -> {
                    if (ch < ' ') fail()
                    out.append(ch)
                }
            }
        }
    }

    private fun number(): JsonValue.Num {
        val start = index
        while (index < text.length && text[index] in "-+.eE0123456789") index++
        val raw = text.substring(start, index)
        if (raw.isEmpty() || raw.toDoubleOrNull() == null) fail()
        return JsonValue.Num(raw)
    }

    private fun literal(word: String, value: JsonValue): JsonValue {
        if (!text.startsWith(word, index)) fail()
        index += word.length
        return value
    }

    private fun peek(): Char = if (index < text.length) text[index] else fail()

    private fun fail(): Nothing = throw JsoncParseException()
}
