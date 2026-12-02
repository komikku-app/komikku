package app.komikku.desktop.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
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
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import java.awt.Color
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * R.2 (`ReaderWidePagesUiTest` "rotate wide pages to fit"): one page slot of the paged viewer shows the next page after
 * a page turn. The new page's image state must not start from the previous page's: neither its image nor its status.
 */
@OptIn(ExperimentalTestApi::class)
class ReaderPageSlotTest {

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
