package fool.akza.foto.data

/**
 * User-selectable interface appearance. Only visual rendering changes; every
 * screen, action and data path is shared between appearances.
 *
 * [AMOLED] is the classic flat pure-black zinc look. [MATTE] is the revision-2
 * matte neumorphic graphite look with raised surfaces, recessed wells and a
 * soft sand accent; it is the default appearance.
 */
enum class Appearance(val key: String) {
    AMOLED("amoled"),
    MATTE("matte");

    companion object {
        fun fromKey(key: String?): Appearance =
            entries.firstOrNull { it.key == key } ?: MATTE
    }
}
