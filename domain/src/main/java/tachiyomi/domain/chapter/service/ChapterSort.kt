package tachiyomi.domain.chapter.service

import tachiyomi.core.common.util.lang.compareToWithCollator
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

fun getChapterSort(
    manga: Manga,
    sortDescending: Boolean = manga.sortDescending(),
    // KMK -->
    useCustomOrder: Boolean = false,
    // KMK <--
): (
    Chapter,
    Chapter,
) -> Int {
    // KMK -->
    val sorting = if (useCustomOrder) Manga.CHAPTER_SORTING_NUMBER else manga.sorting
    // KMK <--
    return when (sorting) {
        Manga.CHAPTER_SORTING_SOURCE -> when (sortDescending) {
            true -> { c1, c2 -> c1.sourceOrder.compareTo(c2.sourceOrder) }
            false -> { c1, c2 -> c2.sourceOrder.compareTo(c1.sourceOrder) }
        }
        Manga.CHAPTER_SORTING_NUMBER -> when (sortDescending) {
            // KMK -->
            true -> { c1, c2 -> c2.readingNumber.compareTo(c1.readingNumber) }
            false -> { c1, c2 -> c1.readingNumber.compareTo(c2.readingNumber) }
            // KMK <--
        }
        Manga.CHAPTER_SORTING_UPLOAD_DATE -> when (sortDescending) {
            true -> { c1, c2 -> c2.dateUpload.compareTo(c1.dateUpload) }
            false -> { c1, c2 -> c1.dateUpload.compareTo(c2.dateUpload) }
        }
        Manga.CHAPTER_SORTING_ALPHABET -> when (sortDescending) {
            // KMK -->
            true -> { c1, c2 -> c2.displayName.compareToWithCollator(c1.displayName) }
            false -> { c1, c2 -> c1.displayName.compareToWithCollator(c2.displayName) }
            // KMK <--
        }
        else -> throw NotImplementedError("Invalid chapter sorting method: ${manga.sorting}")
    }
}
