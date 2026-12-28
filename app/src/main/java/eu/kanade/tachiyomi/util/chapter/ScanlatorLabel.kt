// KMK -->
package eu.kanade.tachiyomi.util.chapter

/**
 * Shows the source next to the scanlator when needed, for example in a merged entry.
 */
fun scanlatorLabel(sourceName: String?, scanlator: String?, showSource: Boolean = true): String? {
    return when {
        scanlator.isNullOrBlank() -> sourceName
        showSource && !sourceName.isNullOrBlank() -> "$sourceName • $scanlator"
        else -> scanlator
    }
}
// KMK <--
