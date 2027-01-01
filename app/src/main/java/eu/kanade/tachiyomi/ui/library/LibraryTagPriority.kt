package eu.kanade.tachiyomi.ui.library

// KMK -->
/**
 * Compares two manga by the user's library tag priority order.
 *
 * Each manga is ranked by its matching tags in priority order, so the
 * highest-priority tag determines its group first and additional matching
 * tags break ties within that group. Manga without any matching tag get an
 * empty rank list, which keeps them before matched manga in ascending order.
 */
internal fun compareMangaByTagPriority(
    genres1: List<String>?,
    genres2: List<String>?,
    tagPriority: List<String>,
): Int {
    val ranks1 = matchedTagRanks(genres1, tagPriority)
    val ranks2 = matchedTagRanks(genres2, tagPriority)
    for (index in 0 until minOf(ranks1.size, ranks2.size)) {
        val result = ranks1[index].compareTo(ranks2[index])
        if (result != 0) return result
    }
    return ranks1.size.compareTo(ranks2.size)
}

private fun matchedTagRanks(
    genres: List<String>?,
    tagPriority: List<String>,
): List<Int> {
    if (genres.isNullOrEmpty() || tagPriority.isEmpty()) return emptyList()
    val genreSet = genres.toSet()
    return tagPriority.mapIndexedNotNull { index, tag ->
        index.takeIf { tag in genreSet }
    }
}
// KMK <--
