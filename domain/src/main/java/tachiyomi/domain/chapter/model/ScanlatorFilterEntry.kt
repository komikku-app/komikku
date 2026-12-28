// KMK -->
package tachiyomi.domain.chapter.model

/**
 * A scanlator shown in the scanlator filter.
 *
 * [sourceId] is the source of the chapters when the manga is a merged entry. It is 0 for normal mangas and for old
 * exclusions that apply to every source.
 */
data class ScanlatorFilterEntry(
    val scanlator: String,
    val sourceId: Long = 0L,
) {
    /** Whether [excluded] matches this entry. A source id of 0 matches every source. */
    fun isExcludedBy(excluded: ScanlatorFilterEntry): Boolean {
        return scanlator == excluded.scanlator && (excluded.sourceId == 0L || excluded.sourceId == sourceId)
    }
}
// KMK <--
