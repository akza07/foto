package fool.akza.foto.data.similarity

/**
 * Nearest-marker resolution for file-backed similarity groups.
 *
 * A directory is a group when it contains `.foto_grouping.jsonc`, so a file's
 * group is the nearest *ancestor directory* holding that marker: its own
 * directory first, then each parent upward. A nested marker owns its whole
 * subtree — markers above it are irrelevant beneath it.
 *
 * Pure Kotlin on purpose: the caller supplies the set of marked directories (in
 * Foto that is [SimilarityStore.markedDirs], a cache read, never a live SAF
 * walk), which keeps this rule unit-testable and keeps the candidate hot path
 * free of filesystem access.
 *
 * Paths use '/' as the separator. Comparison is exact and case-sensitive: the
 * plan documents the case-insensitive-filesystem caveat as a policy matter, and
 * the resolver compares the strings the rest of the app stores. Empty components
 * (trailing slash, duplicate separators) are dropped before comparing, so
 * "/a/b/" and "//a//b" are the same directory; absolute and relative paths are
 * never mixed.
 */
object MarkerResolver {

    /**
     * The nearest ancestor directory of [filePath] that appears in [markedDirs]
     * (the file's own directory first, then upward), or null when no ancestor
     * is marked. Nearest marker wins: a nested marker owns its subtree.
     *
     * The file itself is never a candidate — only directories are. The returned
     * path is the marked directory in normalized form (single separators, no
     * trailing slash), regardless of how it is spelled in [markedDirs], so it can
     * be used directly as a registry key.
     */
    fun nearestMarkedDir(filePath: String, markedDirs: Set<String>): String? =
        nearestMarkedAt(filePath, markedDirs, includeSelf = false)

    /**
     * The owning group directory of a DIRECTORY: [dirPath] itself first, then
     * each parent upward. This is the resolver's directory-side entry point —
     * callers holding a photo's directory (the common cache shape) must not use
     * [nearestMarkedDir], whose input is a file path and which therefore never
     * considers the passed path itself.
     */
    fun nearestMarkedDirOf(dirPath: String, markedDirs: Set<String>): String? =
        nearestMarkedAt(dirPath, markedDirs, includeSelf = true)

    /**
     * Shared walk: ancestors of [path] nearest-first. With [includeSelf] the
     * whole [path] is the first candidate (directory semantics); without it the
     * last component is treated as a file name and dropped (file semantics).
     */
    private fun nearestMarkedAt(path: String, markedDirs: Set<String>, includeSelf: Boolean): String? {
        val file = parse(path) ?: return null
        if (file.parts.isEmpty()) return null

        val marked = HashSet<String>(markedDirs.size)
        for (dir in markedDirs) {
            // Normalizing here (and not in the caller) means a dir stored with a
            // trailing slash still resolves to the canonical spelling.
            parse(dir)?.let { marked += render(it.absolute, it.parts) }
        }
        if (marked.isEmpty()) return null

        // The file's own directory is the last component removed; depth 0 is the
        // root, which only exists for absolute paths.
        val start = if (includeSelf) file.parts.size else file.parts.size - 1
        for (depth in start downTo 0) {
            val candidate = render(file.absolute, file.parts.subList(0, depth))
            if (candidate.isNotEmpty() && candidate in marked) return candidate
        }
        return null
    }

    /**
     * [filePath] as a path relative to [dir] ("sub/IMG.jpg"), or null when
     * filePath is not under dir.
     *
     * Prefix matching is per path component, not per character: "A/B" owns
     * "A/B/c.jpg" and "A/B/sub/d.jpg" but not "A/B2/x.jpg", and a file whose
     * whole path equals [dir] is not *inside* it. Both sides must be absolute or
     * both relative; an empty [filePath] or [dir] yields null. The absolute root
     * owns every absolute path, so the result is then the whole path minus its
     * leading slash.
     */
    fun relativeTo(filePath: String, dir: String): String? {
        val file = parse(filePath) ?: return null
        val base = parse(dir) ?: return null
        if (file.absolute != base.absolute) return null
        // The root ("/"): every file below it is already relative to it.
        if (base.parts.isEmpty()) {
            return if (file.parts.isEmpty()) null else file.parts.joinToString("/")
        }
        if (file.parts.size <= base.parts.size) return null
        for (index in base.parts.indices) {
            if (file.parts[index] != base.parts[index]) return null
        }
        return file.parts.subList(base.parts.size, file.parts.size).joinToString("/")
    }

    /** A path split into its absolute flag and non-empty components. */
    private class Path(val absolute: Boolean, val parts: List<String>)

    /**
     * Splits [raw] into components, dropping empty ones so trailing slashes and
     * duplicated separators compare equal. Null for an empty (or empty-relative)
     * input; a bare "/" parses as the absolute root with no components.
     */
    private fun parse(raw: String): Path? {
        if (raw.isEmpty()) return null
        val absolute = raw.startsWith('/')
        val parts = raw.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() && !absolute) return null
        return Path(absolute, parts)
    }

    private fun render(absolute: Boolean, parts: List<String>): String {
        val joined = parts.joinToString("/")
        return if (absolute) "/$joined" else joined
    }
}
