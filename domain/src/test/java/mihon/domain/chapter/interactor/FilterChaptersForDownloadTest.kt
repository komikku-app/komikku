package mihon.domain.chapter.interactor

import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.collections.shouldContainExactly
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.model.History
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.manga.model.Manga

class FilterChaptersForDownloadTest {

    private val manga: Manga = spyk(Manga.create()).also {
        every { it.id } returns 1L
        every { it.source } returns 2L
        every { it.favorite } returns true
    }

    private val mergedManga: Manga = spyk(Manga.create()).also {
        every { it.id } returns 1L
        every { it.source } returns MERGED_SOURCE_ID
        every { it.favorite } returns true
    }

    private val getChaptersByMangaId = mockk<GetChaptersByMangaId>()
    private val getMergedChaptersByMangaId = mockk<GetMergedChaptersByMangaId>()
    private val getCategories = mockk<GetCategories> {
        coEvery { await(any()) } returns emptyList()
    }
    private val chapterRepository = mockk<ChapterRepository>()
    private val historyRepository = mockk<HistoryRepository>()

    private fun preferences(
        downloadNew: Boolean = true,
        startedOnly: Boolean = false,
        unreadOnly: Boolean = false,
    ): DownloadPreferences = mockk(relaxed = true).apply {
        every { downloadNewChapters.get() } returns downloadNew
        every { downloadNewStartedChaptersOnly.get() } returns startedOnly
        every { downloadNewUnreadChaptersOnly.get() } returns unreadOnly
        every { downloadNewChapterCategories.get() } returns emptySet()
        every { downloadNewChapterCategoriesExclude.get() } returns emptySet()
    }

    private fun interactor(
        preferences: DownloadPreferences,
    ) = FilterChaptersForDownload(
        getChaptersByMangaId = getChaptersByMangaId,
        getMergedChaptersByMangaId = getMergedChaptersByMangaId,
        downloadPreferences = preferences,
        getCategories = getCategories,
        chapterRepository = chapterRepository,
        historyRepository = historyRepository,
    )

    private fun chapter(id: Long, number: Double, read: Boolean = false, lastPageRead: Long = 0L) =
        Chapter.create().copy(id = id, chapterNumber = number, read = read, lastPageRead = lastPageRead)

    private suspend fun stubStoredChapters(chapters: List<Chapter>) {
        coEvery { chapterRepository.getChapterByMangaId(manga.id, applyFilter = false) } returns chapters
    }

    @Test
    fun `downloads new chapters for unstarted manga when started filter is off`() = runBlocking<Unit> {
        val newChapters = listOf(chapter(1, 1.0))

        val result = interactor(preferences(startedOnly = false)).await(manga, newChapters)

        result shouldContainExactly newChapters
        coVerify(exactly = 0) { getChaptersByMangaId.await(any(), any()) }
        coVerify(exactly = 0) { chapterRepository.getChapterByMangaId(any(), any()) }
        coVerify(exactly = 0) { historyRepository.getHistoryByChapterIds(any()) }
    }

    @Test
    fun `skips unstarted manga when started filter is on`() = runBlocking<Unit> {
        stubStoredChapters(emptyList())

        val result = interactor(preferences(startedOnly = true)).await(manga, listOf(chapter(2, 2.0)))

        result shouldContainExactly emptyList()
    }

    @Test
    fun `started check ignores chapter visibility filters`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns emptyList()
        stubStoredChapters(listOf(chapter(1, 1.0, read = true)))
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true, unreadOnly = true))
            .await(manga, newChapters)

        result shouldContainExactly newChapters
        coVerify(exactly = 1) { getChaptersByMangaId.await(any(), any()) }
    }

    @Test
    fun `started check ignores merged chapter deduplication`() = runBlocking<Unit> {
        coEvery {
            chapterRepository.getMergedChapterByMangaId(mergedManga.id, applyFilter = false)
        } returns listOf(chapter(1, 1.0, read = true))
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(mergedManga, newChapters)

        result shouldContainExactly newChapters
        coVerify(exactly = 0) { getMergedChaptersByMangaId.await(any(), any(), any()) }
    }

    @Test
    fun `downloads new chapters when a chapter has reading progress`() = runBlocking<Unit> {
        stubStoredChapters(listOf(chapter(1, 1.0, lastPageRead = 3)))
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, newChapters)

        result shouldContainExactly newChapters
    }

    @Test
    fun `downloads new chapters when a chapter was opened on its first page`() = runBlocking<Unit> {
        val firstChapter = chapter(1, 1.0)
        stubStoredChapters(listOf(firstChapter))
        coEvery { historyRepository.getHistoryByChapterIds(listOf(firstChapter.id)) } returns listOf(
            History.create().copy(chapterId = firstChapter.id),
        )
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, newChapters)

        result shouldContainExactly newChapters
    }

    @Test
    fun `allows downloads when chapter lookup fails`() = runBlocking<Unit> {
        coEvery { chapterRepository.getChapterByMangaId(any(), any()) } throws RuntimeException("db error")
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, newChapters)

        result shouldContainExactly newChapters
    }

    @Test
    fun `allows downloads when history lookup fails`() = runBlocking<Unit> {
        stubStoredChapters(listOf(chapter(1, 1.0)))
        coEvery { historyRepository.getHistoryByChapterIds(any()) } throws RuntimeException("db error")
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, newChapters)

        result shouldContainExactly newChapters
    }

    @Test
    fun `combines started filter with duplicate read chapter filter`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns listOf(chapter(1, 1.0, read = true))
        stubStoredChapters(listOf(chapter(1, 1.0, read = true)))
        val duplicate = chapter(2, 1.0)
        val fresh = chapter(3, 2.0)

        val result = interactor(preferences(startedOnly = true, unreadOnly = true))
            .await(manga, listOf(duplicate, fresh))

        result shouldContainExactly listOf(fresh)
    }

    @Test
    fun `skips unstarted manga when both started and unread filters are on`() = runBlocking<Unit> {
        stubStoredChapters(emptyList())

        val result = interactor(preferences(startedOnly = true, unreadOnly = true))
            .await(manga, listOf(chapter(2, 2.0)))

        result shouldContainExactly emptyList()
        coVerify(exactly = 0) { getChaptersByMangaId.await(any(), any()) }
    }
}
