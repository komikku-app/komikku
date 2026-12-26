package eu.kanade.tachiyomi.data.cache

import android.content.Context
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import kotlin.concurrent.thread

class ChapterCacheTest {

    @TempDir
    lateinit var tempDir: File

    private lateinit var cache: ChapterCache

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = mockk<Context> {
            every { cacheDir } returns tempDir
        }
        val readerPreferences = mockk<ReaderPreferences> {
            every { cacheSize } returns InMemoryPreference("cache_size", null, "75")
        }
        cache = ChapterCache(context, Json { ignoreUnknownKeys = true }, readerPreferences)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `putImageToCache stores the image`() {
        val url = "https://example.com/page-1.jpg"
        val bytes = "stored-image".toByteArray()

        cache.putImageToCache(url, response(bytes))

        cache.isImageInCache(url) shouldBe true
        cache.getImageFile(url).readBytes() shouldBe bytes
    }

    /**
     * DiskLruCache.edit(key) rejects a second concurrent writer with null, so before the
     * per-key locks the second put silently dropped its body and the first writer's image
     * won the entry. With the locks the second writer waits for the commit and replaces it.
     */
    @Test
    fun `concurrent same-key puts both land`() {
        val url = "https://example.com/same-page.jpg"
        val firstRead = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        // Parked mid-stream with the entry's editor open
        val firstPut = thread(name = "put-first", isDaemon = true) {
            cache.putImageToCache(url, response(gatedBody("first-image".toByteArray(), firstRead, releaseFirst)))
        }
        runBlocking { withTimeout(5_000) { firstRead.await() } }

        val secondPut = thread(name = "put-second", isDaemon = true) {
            cache.putImageToCache(url, response("second-image".toByteArray()))
        }
        // Wait until the second put has either parked on the key's stripe lock (with the
        // fix) or returned dropped (without it), while the first writer still holds the
        // editor. Releasing too early would let the second put reach edit() after the first
        // commit and pass on both versions.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (secondPut.isAlive && secondPut.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }
        (secondPut.state == Thread.State.BLOCKED || !secondPut.isAlive) shouldBe true

        releaseFirst.complete(Unit)
        firstPut.join(10_000)
        secondPut.join(10_000)

        cache.isImageInCache(url) shouldBe true
        cache.getImageFile(url).readBytes() shouldBe "second-image".toByteArray()
    }

    @Test
    fun `putPageListToCache stores the page list`() {
        val chapter = Chapter.create().copy(id = 1L, mangaId = 1L, url = "/chapter")
        val pages = listOf(Page(0, imageUrl = "https://example.com/page-1.jpg"))

        cache.putPageListToCache(chapter, pages)

        cache.getPageListFromCache(chapter).first().imageUrl shouldBe pages.first().imageUrl
    }

    private fun response(bytes: ByteArray): Response = response(bytes.toResponseBody("image/jpeg".toMediaType()))

    private fun response(body: ResponseBody): Response = Response.Builder()
        .request(Request.Builder().url("https://example.com").build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body)
        .build()

    /** A body whose first read parks on [gate], so the writer holds the entry's editor open. */
    private fun gatedBody(bytes: ByteArray, firstRead: CompletableDeferred<Unit>, gate: CompletableDeferred<Unit>): ResponseBody {
        return object : ResponseBody() {
            override fun contentType() = "image/jpeg".toMediaType()

            override fun contentLength(): Long = bytes.size.toLong()

            override fun source(): BufferedSource = object : Source {
                private var done = false

                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (!done) {
                        done = true
                        firstRead.complete(Unit)
                        runBlocking { gate.await() }
                        sink.write(bytes)
                        return bytes.size.toLong()
                    }
                    return -1L
                }

                override fun close() {}

                override fun timeout(): Timeout = Timeout.NONE
            }.buffer()
        }
    }
}
