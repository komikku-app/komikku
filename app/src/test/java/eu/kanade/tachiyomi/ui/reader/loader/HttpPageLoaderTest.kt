package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class HttpPageLoaderTest {

    private fun <T> preference(value: T): Preference<T> = mockk {
        every { get() } returns value
    }

    private val chapterCache = mockk<ChapterCache>(relaxed = true) {
        every { isImageInCache(any()) } returns false
        every { getImageFile(any()) } returns File("image")
    }

    private val dataSaver = preference(SourcePreferences.DataSaver.NONE)
    private val sourcePreferences = mockk<SourcePreferences>()
    private val readerPreferences = mockk<ReaderPreferences>()

    private val source = mockk<HttpSource>()

    init {
        every { sourcePreferences.dataSaver } returns dataSaver
        every { readerPreferences.readerThreads } returns preference(1)
        every { readerPreferences.preloadSize } returns preference(1)
        every { readerPreferences.aggressivePageLoading } returns preference(false)
        every { readerPreferences.readerInstantRetry } returns preference(true)
    }

    @Test
    fun `current page preempts an in-flight preload`() = runBlocking {
        val preloadStarted = CompletableDeferred<Unit>()
        val preloadAttempts = AtomicInteger()
        coEvery { source.getImage(any()) } coAnswers {
            val page = firstArg<Page>()
            if (page.index == 1 && preloadAttempts.incrementAndGet() == 1) {
                preloadStarted.complete(Unit)
                awaitCancellation()
            }
            mockk<Response>(relaxed = true)
        }

        val chapter = ReaderChapter(
            Chapter.create().copy(id = 1L, mangaId = 2L, url = "/chapter", name = "Chapter"),
        )
        val pages = (0..2).map { ReaderPage(it, "/page/$it", "https://example.test/page/$it") }
        pages.forEach { it.chapter = chapter }
        chapter.state = ReaderChapter.State.Loaded(pages)

        val loader = HttpPageLoader(chapter, source, chapterCache, readerPreferences, sourcePreferences)
        val currentJob = launch { loader.loadPage(pages[0]) }
        val nextJob = try {
            withTimeout(5000) { pages[0].statusFlow.first { it == Page.State.Ready } }
            withTimeout(5000) { preloadStarted.await() }

            // The only worker is busy preloading page 1. The current page must cancel that preload and load first.
            launch { loader.loadPage(pages[2]) }.also {
                withTimeout(5000) { pages[2].statusFlow.first { it == Page.State.Ready } }
            }
        } catch (e: Throwable) {
            currentJob.cancel()
            loader.recycle()
            throw e
        }

        try {
            withTimeout(5000) { pages[1].statusFlow.first { it == Page.State.Ready } }
            preloadAttempts.get() shouldBe 2
        } finally {
            currentJob.cancel()
            nextJob.cancel()
            loader.recycle()
        }
    }
}
