package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class HttpPageLoaderTest {

    /**
     * The loader runs two reader threads (`eh_reader_threads`) over one queue, and a page is in it once per
     * [HttpPageLoader.loadPage] call (the viewer's preload and its shown page both call it). The chapter cache below
     * behaves like the real one where it matters: one editor per key, so a second concurrent write returns without
     * writing. Its cache lookup waits (at most a second) for a second caller, which keeps the first thread from marking
     * the page as downloading before the second thread could take the page too.
     */
    @Test
    fun `a page asked for twice at once is downloaded once and is ready only once its image is cached`(): Unit =
        runBlocking {
            val cached = AtomicBoolean(false)
            val lookups = CountDownLatch(2)
            val editorTaken = AtomicBoolean(false)
            val chapterCache = mockk<ChapterCache> {
                every { isImageInCache(IMAGE_URL) } answers {
                    lookups.countDown()
                    lookups.await(1, TimeUnit.SECONDS)
                    cached.get()
                }
                every { putImageToCache(IMAGE_URL, any()) } answers {
                    if (editorTaken.compareAndSet(false, true)) {
                        Thread.sleep(300)
                        cached.set(true)
                    }
                }
                every { getImageFile(IMAGE_URL) } returns File("unused")
            }
            val source = mockk<HttpSource> {
                coEvery { getImage(any()) } answers { imageResponse() }
            }
            val chapter = ReaderChapter(mockk<Chapter>(relaxed = true))
            val loader = HttpPageLoader(
                chapter = chapter,
                source = source,
                chapterCache = chapterCache,
                readerPreferences = readerPreferences(),
                sourcePreferences = sourcePreferences(),
            )
            val page = ReaderPage(0, "https://example.org/page/1", IMAGE_URL).also { it.chapter = chapter }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val cachedAtFirstReady = scope.async {
                    page.statusFlow.first { it == Page.State.Ready }
                    cached.get()
                }
                repeat(2) { scope.launch { loader.loadPage(page) } }

                withTimeout(10_000) { cachedAtFirstReady.await() } shouldBe true
                // A second download, if one started, has ended by now
                Thread.sleep(1_500)
                coVerify(exactly = 1) { source.getImage(any()) }
            } finally {
                scope.cancel()
                loader.recycle()
            }
        }

    /**
     * Only what the loader reads: the preference classes build every preference up front, and
     * [InMemoryPreferenceStore] has no string sets.
     */
    private fun readerPreferences() = mockk<ReaderPreferences> {
        every { preloadSize } returns preference("eh_preload_size", 10)
        every { readerThreads } returns preference("eh_reader_threads", 2)
        every { aggressivePageLoading } returns preference("eh_aggressive_page_loading", false)
        every { readerInstantRetry } returns preference("eh_reader_instant_retry", true)
    }

    private fun sourcePreferences() = mockk<SourcePreferences> {
        every { dataSaver } returns preference("data_saver", SourcePreferences.DataSaver.NONE)
        every { dataSaverExcludedSources } returns preference("data_saver_excluded", emptySet())
    }

    private fun <T> preference(key: String, defaultValue: T) =
        InMemoryPreferenceStore.InMemoryPreference(key, null, defaultValue)

    private fun imageResponse() = Response.Builder()
        .request(Request.Builder().url(IMAGE_URL).build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(byteArrayOf(1, 2, 3).toResponseBody())
        .build()

    private companion object {
        const val IMAGE_URL = "https://example.org/1.png"
    }
}
