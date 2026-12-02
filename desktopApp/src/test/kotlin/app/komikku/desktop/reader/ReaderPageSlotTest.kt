package app.komikku.desktop.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.komikku.desktop.ui.reader.ReaderImages
import app.komikku.desktop.ui.reader.ReaderPageSlot
import app.komikku.desktop.ui.reader.rememberAnimationFrames
import app.komikku.shared.reader.image.DecodeRequest
import app.komikku.shared.reader.image.PixelSize
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import java.awt.Color
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * R.2 (`ReaderWidePagesUiTest` "rotate wide pages to fit"): one page slot of the paged viewer shows the next page after
 * a page turn. The new page's image state must not start from the previous page's: neither its image nor its status.
 */
@OptIn(ExperimentalTestApi::class)
class ReaderPageSlotTest {

    // The decoded-page cache is shared by the whole process: every method starts from an empty one (page keys repeat)
    @BeforeEach
    fun clearImageCaches() {
        ReaderImages.cache.clear()
        ReaderImages.animations.clear()
        ReaderImages.decodeRetries.clear()
    }

    private val chapter = ReaderChapter(Chapter.create().copy(id = 4242, mangaId = 1, url = "/chapter/4242", name = "Chapter"))

    private fun page(index: Int, status: Page.State, width: Int = 80, height: Int = 100) = ReaderPage(index).also {
        it.chapter = chapter
        if (status == Page.State.Ready) {
            val bytes = TestImages.encode(width, height)
            it.stream = { bytes.inputStream() }
        }
        it.status = status
    }

    private fun ReaderPage.ready(width: Int, height: Int) {
        val bytes = TestImages.encode(width, height)
        stream = { bytes.inputStream() }
        status = Page.State.Ready
    }

    @Test
    fun `a page that finishes loading between two frames after a page turn is shown`() = runDesktopComposeUiTest {
        val first = page(0, Page.State.Ready)
        val next = page(1, Page.State.DownloadImage)
        var shown by mutableStateOf(first)
        setContent {
            ReaderPageSlot(shown, maxWidth = 800, colorFilter = null, onRetry = {}) { decoded ->
                Box(Modifier.testTag("image-${decoded.source.width}x${decoded.source.height}"))
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-80x100").fetchSemanticsNodes().isNotEmpty() }

        // The turn is composed while the next page still downloads; it finishes before the following frame
        mainClock.autoAdvance = false
        shown = next
        mainClock.advanceTimeByFrame()
        next.ready(200, 100)
        mainClock.autoAdvance = true

        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-200x100").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a page turn never shows the previous page's image for the next page`() = runDesktopComposeUiTest {
        val first = page(0, Page.State.Ready)
        val next = page(1, Page.State.DownloadImage)
        var shown by mutableStateOf(first)
        val seen = CopyOnWriteArrayList<Pair<Int, PixelSize>>()
        setContent {
            val page = shown
            ReaderPageSlot(page, maxWidth = 800, colorFilter = null, onRetry = {}) { decoded ->
                seen += page.index to decoded.source
                Box(Modifier.testTag("image-${decoded.source.width}x${decoded.source.height}"))
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-80x100").fetchSemanticsNodes().isNotEmpty() }

        shown = next
        waitForIdle()
        next.ready(200, 100)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-200x100").fetchSemanticsNodes().isNotEmpty() }
        // The paged viewer reports the shown image's size for the page it shows (wide pages): never the previous one's
        seen shouldNotContain (1 to PixelSize(80, 100))
    }

    @Test
    fun `a page turn never plays the previous page's animation for the next page`() = runDesktopComposeUiTest {
        val gif = TestImages.animatedGif(80, 120, listOf(Color.RED, Color.GREEN, Color.BLUE))
        val animated = page(0, Page.State.DownloadImage).apply {
            stream = { gif.inputStream() }
            status = Page.State.Ready
        }
        val still = page(1, Page.State.Ready)
        val decode = { page: ReaderPage -> runBlocking { ReaderImages.decoder.decode(page.stream!!, DecodeRequest(maxWidth = 800)) } }
        var shown by mutableStateOf(animated to decode(animated))
        val seen = CopyOnWriteArrayList<Pair<Int, Int>>()
        setContent {
            val (page, decoded) = shown
            seen += page.index to rememberAnimationFrames(page, decoded, maxWidth = 800, shown = true).size
        }
        waitUntil(timeoutMillis = 10_000) { seen.lastOrNull() == (0 to 3) }

        shown = still to decode(still)
        waitForIdle()
        seen.last() shouldBe (1 to 0)
        seen shouldNotContain (1 to 3)
    }

    @Test
    fun `a decode width change during a decode keeps the old image until the new one is ready`() = runDesktopComposeUiTest {
        val bytes = TestImages.encode(3000, 4000)
        val gate = AtomicReference(CountDownLatch(0))
        val opens = AtomicInteger()
        val page = page(0, Page.State.DownloadImage).apply {
            stream = {
                opens.incrementAndGet()
                gate.get().await()
                bytes.inputStream()
            }
            status = Page.State.Ready
        }
        var maxWidth by mutableIntStateOf(200)
        val seen = CopyOnWriteArrayList<Int>()
        setContent {
            ReaderPageSlot(page, maxWidth = maxWidth, colorFilter = null, onRetry = {}) { decoded ->
                seen += decoded.decoded.width
                Box(Modifier.testTag("image-${decoded.decoded.width}"))
            }
        }
        // Decoded at the first width (bucket 256)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-256").fetchSemanticsNodes().isNotEmpty() }

        // A wider slot: its decode is held up, the first image stays on screen meanwhile
        gate.set(CountDownLatch(1))
        maxWidth = 800
        waitUntil(timeoutMillis = 10_000) { opens.get() == 2 }
        waitForIdle()
        onAllNodesWithTag("image-256").fetchSemanticsNodes().size shouldBe 1
        onAllNodesWithTag("page-placeholder-0").fetchSemanticsNodes().size shouldBe 0

        // The width changes again during that decode: it is cancelled, never shown, and the first image still stays
        maxWidth = 1500
        waitUntil(timeoutMillis = 10_000) { opens.get() == 3 }
        waitForIdle()
        onAllNodesWithTag("image-256").fetchSemanticsNodes().size shouldBe 1
        onAllNodesWithTag("page-placeholder-0").fetchSemanticsNodes().size shouldBe 0

        gate.get().countDown()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-1536").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("image-256").fetchSemanticsNodes().size shouldBe 0
        seen shouldNotContain 1024
        seen.distinct() shouldBe listOf(256, 1536)
    }

    @Test
    fun `retry after a page failed to load shows the page once it is loaded again`() = runDesktopComposeUiTest {
        val page = page(0, Page.State.Error(IOException("Download failed")))
        var retries = 0
        setContent {
            ReaderPageSlot(page, maxWidth = 800, colorFilter = null, onRetry = { retries++ }) { decoded ->
                Box(Modifier.testTag("image-${decoded.source.width}x${decoded.source.height}"))
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("page-error").fetchSemanticsNodes().isNotEmpty() }

        // What the loader does for the retry of a page in Error: reset it, then load it again
        onNodeWithTag("page-retry").performClick()
        retries shouldBe 1
        page.status = Page.State.Queue
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("page-placeholder-0").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("page-error").fetchSemanticsNodes().size shouldBe 0
        page.ready(120, 90)

        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-120x90").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `retry after a decode failure decodes the page again`() = runDesktopComposeUiTest {
        val good = TestImages.encode(120, 90)
        val bytes = AtomicReference(good.copyOf(30)) // a cut-off file: the page is Ready, its decode fails
        val page = page(0, Page.State.DownloadImage).apply {
            stream = { bytes.get().inputStream() }
            status = Page.State.Ready
        }
        var loaderRetries = 0
        setContent {
            ReaderPageSlot(page, maxWidth = 800, colorFilter = null, onRetry = { loaderRetries++ }) { decoded ->
                Box(Modifier.testTag("image-${decoded.source.width}x${decoded.source.height}"))
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("page-error").fetchSemanticsNodes().isNotEmpty() }
        page.status shouldBe Page.State.Ready

        // The file is fine on the next read (a re-downloaded or repaired cache entry): Retry decodes it again
        bytes.set(good)
        onNodeWithTag("page-retry").performClick()

        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("image-120x90").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("page-error").fetchSemanticsNodes().size shouldBe 0
        // The loader had nothing to retry for a page that is Ready
        loaderRetries shouldBe 0
    }
}
