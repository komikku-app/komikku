package eu.kanade.domain.track.interactor

import eu.kanade.domain.download.interactor.RemoveReadChaptersFromDownloadQueue
import eu.kanade.tachiyomi.data.track.Tracker
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track

// KMK -->
class SyncChapterProgressWithTrackTest {

    private val updateChapter = mockk<UpdateChapter>()
    private val insertTrack = mockk<InsertTrack>()
    private val getChaptersByMangaId = mockk<GetChaptersByMangaId>()
    private val removeReadChaptersFromDownloadQueue = mockk<RemoveReadChaptersFromDownloadQueue>(relaxed = true)
    private val tracker = mockk<Tracker>(relaxed = true)

    private val interactor = SyncChapterProgressWithTrack(
        updateChapter = updateChapter,
        insertTrack = insertTrack,
        getChaptersByMangaId = getChaptersByMangaId,
        removeReadChaptersFromDownloadQueue = removeReadChaptersFromDownloadQueue,
    )

    private fun chapter(
        id: Long,
        number: Double,
        read: Boolean = false,
        sourceOrder: Long,
        name: String = "",
    ) = Chapter.create().copy(
        id = id,
        mangaId = MANGA_ID,
        chapterNumber = number,
        read = read,
        sourceOrder = sourceOrder,
        name = name,
    )

    private fun track(lastChapterRead: Double) = Track(
        id = 1,
        mangaId = MANGA_ID,
        trackerId = 1,
        remoteId = 1,
        libraryId = null,
        title = "Manga",
        lastChapterRead = lastChapterRead,
        totalChapters = 0,
        status = 1,
        score = 0.0,
        remoteUrl = "",
        startDate = 0,
        finishDate = 0,
        private = false,
    )

    @Test
    fun `tracker progress does not mark skipped half chapters as read`() = runBlocking<Unit> {
        val chapters = listOf(
            chapter(1, 1.0, sourceOrder = 6),
            chapter(2, 2.0, sourceOrder = 5),
            chapter(3, 3.0, sourceOrder = 4),
            chapter(4, 4.0, sourceOrder = 3),
            chapter(5, 5.0, sourceOrder = 2),
            chapter(55, 5.5, sourceOrder = 1, name = "Chapter 5.5 Bonus"),
            chapter(6, 6.0, sourceOrder = 0),
        )
        coEvery { getChaptersByMangaId.await(MANGA_ID) } returns chapters
        every { tracker.hasNotStartedReading(any()) } returns false

        val chapterUpdates = slot<List<ChapterUpdate>>()
        coEvery { updateChapter.awaitAll(capture(chapterUpdates)) } returns Unit
        val queuedChapters = slot<List<Chapter>>()
        coEvery { removeReadChaptersFromDownloadQueue.await(capture(queuedChapters)) } returns Unit

        interactor.sync(MANGA_ID, track(lastChapterRead = 6.0), tracker) shouldBe 6

        chapterUpdates.captured.map { it.id } shouldBe listOf(1L, 2L, 3L, 4L, 5L, 6L)
        chapterUpdates.captured.all { it.read == true } shouldBe true
        coVerify(exactly = 1) { removeReadChaptersFromDownloadQueue.await(any()) }
        queuedChapters.captured.map { it.id } shouldBe listOf(1L, 2L, 3L, 4L, 5L, 6L)
    }

    @Test
    fun `read higher-numbered extra chapter does not advance tracker progress`() = runBlocking<Unit> {
        val chapters = (1..5).map { number ->
            chapter(number.toLong(), number.toDouble(), read = true, sourceOrder = 5L - number)
        } + chapter(105, 10.5, read = true, sourceOrder = 0, name = "Chapter 10.5 Extra")
        coEvery { getChaptersByMangaId.await(MANGA_ID) } returns chapters
        every { tracker.hasNotStartedReading(any()) } returns false

        interactor.sync(MANGA_ID, track(lastChapterRead = 5.0), tracker) shouldBe null

        coVerify(exactly = 0) { tracker.update(any(), any()) }
        coVerify(exactly = 0) { insertTrack.await(any()) }
        coVerify(exactly = 0) { updateChapter.awaitAll(any()) }
    }

    @Test
    fun `legitimate fractional chapter is marked read`() = runBlocking<Unit> {
        val chapters = listOf(
            chapter(1, 1.0, sourceOrder = 3, name = "Chapter 1"),
            chapter(2, 2.0, sourceOrder = 2, name = "Chapter 2"),
            chapter(25, 2.5, sourceOrder = 1, name = "Chapter 2.5"),
        )
        coEvery { getChaptersByMangaId.await(MANGA_ID) } returns chapters
        every { tracker.hasNotStartedReading(any()) } returns false
        val chapterUpdates = slot<List<ChapterUpdate>>()
        coEvery { updateChapter.awaitAll(capture(chapterUpdates)) } returns Unit
        coEvery { removeReadChaptersFromDownloadQueue.await(any()) } returns Unit

        interactor.sync(MANGA_ID, track(lastChapterRead = 2.5), tracker) shouldBe 2

        chapterUpdates.captured.map { it.id } shouldBe listOf(1L, 2L, 25L)
    }

    private companion object {
        const val MANGA_ID = 1L
    }
}
// KMK <--
