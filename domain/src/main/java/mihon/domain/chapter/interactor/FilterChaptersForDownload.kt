package mihon.domain.chapter.interactor

import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.manga.model.Manga

/**
 * Interactor responsible for determining which chapters of a manga should be downloaded.
 *
 * @property getChaptersByMangaId Interactor for retrieving chapters by manga ID.
 * @property downloadPreferences User preferences related to chapter downloads.
 * @property getCategories Interactor for retrieving categories associated with a manga.
 */
class FilterChaptersForDownload(
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getMergedChaptersByMangaId: GetMergedChaptersByMangaId,
    private val downloadPreferences: DownloadPreferences,
    private val getCategories: GetCategories,
    // KMK -->
    private val chapterRepository: ChapterRepository,
    private val historyRepository: HistoryRepository,
    // KMK <--
) {

    /**
     * Determines which chapters of a manga should be downloaded based on user preferences.
     * This should check if user preferences & manga's categories allowed to download
     *
     * @param manga The manga for which chapters may be downloaded.
     * @param newChapters The list of new chapters available for the manga.
     * @return A list of chapters that should be downloaded
     */
    suspend fun await(manga: Manga, newChapters: List<Chapter>): List<Chapter> {
        if (
            newChapters.isEmpty() ||
            !downloadPreferences.downloadNewChapters.get() ||
            !manga.shouldDownloadNewChapters()
        ) {
            return emptyList()
        }

        // KMK -->
        val startedChaptersOnly = downloadPreferences.downloadNewStartedChaptersOnly.get()
        val unreadChaptersOnly = downloadPreferences.downloadNewUnreadChaptersOnly.get()
        if (!unreadChaptersOnly && !startedChaptersOnly) return newChapters
        if (startedChaptersOnly && !hasStartedReading(manga)) return emptyList()
        if (!unreadChaptersOnly) return newChapters
        // KMK <--

        // SY -->
        val existingChapters = if (manga.source == MERGED_SOURCE_ID) {
            getMergedChaptersByMangaId.await(manga.id, /* KMK --> */ applyFilter = true /* KMK <-- */)
        } else {
            getChaptersByMangaId.await(manga.id, /* KMK --> */ applyFilter = true /* KMK <-- */)
        }

        val readChapterNumbers = existingChapters
            // SY <--
            .asSequence()
            .filter { it.read && it.isRecognizedNumber }
            .map { it.chapterNumber }
            .toSet()

        return newChapters.filterNot { it.chapterNumber in readChapterNumbers }
    }

    // KMK -->
    /**
     * Checks reading progress against unfiltered, non-deduplicated chapters so hidden or merged-away
     * chapters still count as started. History rows cover a chapter opened on its first page, where
     * `lastPageRead` stays 0. On query failure, allows the download rather than dropping it.
     */
    private suspend fun hasStartedReading(manga: Manga): Boolean {
        val chapters = try {
            if (manga.source == MERGED_SOURCE_ID) {
                chapterRepository.getMergedChapterByMangaId(manga.id, applyFilter = false)
            } else {
                chapterRepository.getChapterByMangaId(manga.id, applyFilter = false)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.WARN, e) { "Failed to load chapters for started check of manga ${manga.id}" }
            return true
        }

        if (chapters.any { it.read || it.lastPageRead > 0L }) return true
        if (chapters.isEmpty()) return false

        return try {
            historyRepository.getHistoryByChapterIds(chapters.map { it.id }).isNotEmpty()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.WARN, e) { "Failed to load history for started check of manga ${manga.id}" }
            true
        }
    }
    // KMK <--

    /**
     * Determines whether new chapters should be downloaded for the manga based on user preferences and the
     * categories to which the manga belongs.
     *
     * @return `true` if chapters of the manga should be downloaded
     */
    private suspend fun Manga.shouldDownloadNewChapters(): Boolean {
        if (!favorite) return false

        val categories = getCategories.await(id).map { it.id }.ifEmpty { listOf(DEFAULT_CATEGORY_ID) }
        val includedCategories = downloadPreferences.downloadNewChapterCategories.get().map { it.toLong() }
        val excludedCategories = downloadPreferences.downloadNewChapterCategoriesExclude.get().map { it.toLong() }

        return when {
            // Default Download from all categories
            includedCategories.isEmpty() && excludedCategories.isEmpty() -> true
            // In excluded category
            categories.any { it in excludedCategories } -> false
            // Included category not selected
            includedCategories.isEmpty() -> true
            // In included category
            else -> categories.any { it in includedCategories }
        }
    }

    companion object {
        private const val DEFAULT_CATEGORY_ID = 0L
    }
}
