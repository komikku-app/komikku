// KMK -->
package tachiyomi.domain.chapter.model

/**
 * A scanlator shown in the scanlator filter.
 *
 * [sourceId] is the source of the chapters when the manga is a merged entry. It is [WILDCARD_SOURCE_ID] for normal
 * mangas and for old exclusions that apply to every source. Source 0 is the local source.
 */
data class ScanlatorFilterEntry(
    val scanlator: String,
    val sourceId: Long = WILDCARD_SOURCE_ID,
) {
    /** Whether [excluded] matches this entry. [WILDCARD_SOURCE_ID] matches every source. */
    fun isExcludedBy(excluded: ScanlatorFilterEntry): Boolean {
        return scanlator == excluded.scanlator &&
            (excluded.sourceId == WILDCARD_SOURCE_ID || excluded.sourceId == sourceId)
    }

    companion object {
        const val WILDCARD_SOURCE_ID = -1L
    }
}
// KMK <--
