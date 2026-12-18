package mihon.domain.chapter.interactor

import io.kotest.matchers.collections.shouldContainExactly
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.GetMergedChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.model.Manga

class FilterChaptersForDownloadTest {

    private val manga: Manga = spyk(Manga.create()).also {
        every { it.id } returns 1L
        every { it.source } returns 2L
        every { it.favorite } returns true
    }

    private val getChaptersByMangaId = mockk<GetChaptersByMangaId>()
    private val getMergedChaptersByMangaId = mockk<GetMergedChaptersByMangaId>()
    private val getCategories = mockk<GetCategories> {
        coEvery { await(any()) } returns emptyList()
    }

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

    private fun interactor(preferences: DownloadPreferences) = FilterChaptersForDownload(
        getChaptersByMangaId = getChaptersByMangaId,
        getMergedChaptersByMangaId = getMergedChaptersByMangaId,
        downloadPreferences = preferences,
        getCategories = getCategories,
    )

    private fun chapter(id: Long, number: Double, read: Boolean = false, lastPageRead: Long = 0L) =
        Chapter.create().copy(id = id, chapterNumber = number, read = read, lastPageRead = lastPageRead)

    @Test
    fun `downloads new chapters for unstarted manga when started filter is off`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns emptyList()
        val newChapters = listOf(chapter(1, 1.0))

        val result = interactor(preferences(startedOnly = false)).await(manga, newChapters)

        result shouldContainExactly newChapters
        verify(exactly = 0) { getChaptersByMangaId.await(any(), any()) }
    }

    @Test
    fun `skips unstarted manga when started filter is on`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns listOf(chapter(1, 1.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, listOf(chapter(2, 2.0)))

        result shouldContainExactly emptyList()
    }

    @Test
    fun `downloads new chapters when a chapter was read`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns listOf(chapter(1, 1.0, read = true))
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, newChapters)

        result shouldContainExactly newChapters
    }

    @Test
    fun `downloads new chapters when a chapter has reading progress`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns listOf(chapter(1, 1.0, lastPageRead = 3))
        val newChapters = listOf(chapter(2, 2.0))

        val result = interactor(preferences(startedOnly = true)).await(manga, newChapters)

        result shouldContainExactly newChapters
    }

    @Test
    fun `combines started filter with duplicate read chapter filter`() = runBlocking<Unit> {
        coEvery { getChaptersByMangaId.await(any(), any()) } returns listOf(chapter(1, 1.0, read = true))
        val duplicate = chapter(2, 1.0)
        val fresh = chapter(3, 2.0)

        val result = interactor(preferences(startedOnly = true, unreadOnly = true))
            .await(manga, listOf(duplicate, fresh))

        result shouldContainExactly listOf(fresh)
    }
}
