package exh.md.utils

/**
 * Which title of a manga to show, as set by the `preferredTitle` preference of the MangaDex extension.
 */
enum class MdPreferredTitle(val value: String) {
    /** The title in the source's language. */
    EXTENSION("extension"),

    /** The romanized title of the original language, for the languages that have one. */
    ROMANIZED("romanized"),

    /** The title MangaDex lists the manga under. */
    MAIN("main"),
    ;

    companion object {
        fun fromValue(value: String?): MdPreferredTitle? = entries.firstOrNull { it.value == value }
    }
}
