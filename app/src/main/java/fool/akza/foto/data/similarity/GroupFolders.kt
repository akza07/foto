package fool.akza.foto.data.similarity

/**
 * Naming for the duplicate-group folders: "<prefix>-N", e.g. "Group-1".
 *
 * The prefix is a setting ([fool.akza.foto.data.AppSettings.similarityGroupFolderPrefix]),
 * and the similarity pipeline ignores every directory whose name starts with
 * it, so grouped photos stop appearing as similar while staying visible in the
 * gallery.
 */
object GroupFolders {

    const val DefaultPrefix = "Group"

    /** Longest prefix accepted; folder names stay glanceable. */
    private const val MaxPrefixLength = 40

    /** Why a prefix was refused by [validate]. */
    enum class PrefixError { BLANK, TOO_LONG, SEPARATOR, HIDDEN }

    /**
     * Null when [prefix] is usable as a folder name, else the reason. Folder
     * names must not be blank, carry a path separator, or start with a dot
     * (dot-names are treated as hidden by several providers).
     */
    fun validate(prefix: String): PrefixError? = when {
        prefix.isBlank() -> PrefixError.BLANK
        prefix.length > MaxPrefixLength -> PrefixError.TOO_LONG
        prefix.contains('/') || prefix.contains('\\') -> PrefixError.SEPARATOR
        prefix.trimStart().startsWith(".") -> PrefixError.HIDDEN
        else -> null
    }

    /** "Group" + 1 → "Group-1". */
    fun folderName(prefix: String, number: Int): String = "$prefix-$number"

    /**
     * The N of a "<prefix>-N" directory name, or null when the name does not
     * follow the pattern ("Group-x" → null). Case-insensitive on the prefix,
     * so renaming the case of an existing folder never forks the numbering.
     */
    fun folderNumber(name: String, prefix: String): Int? {
        if (!name.startsWith(prefix, ignoreCase = true)) return null
        val rest = name.drop(prefix.length)
        if (!rest.startsWith("-")) return null
        return rest.drop(1).takeWhile { it.isDigit() }.toIntOrNull()
    }
}
