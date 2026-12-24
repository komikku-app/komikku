package eu.kanade.tachiyomi.source.online

import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class HttpSourceRelatedMangasTest {

    private val manga = SManga.create().apply {
        url = "/manga/1"
        title = "Title"
    }
    private val related = SManga.create().apply {
        url = "/manga/2"
        title = "Related"
    }

    @Test
    fun `a source with popularMangaParse gets its related mangas from the manga's page`() = runBlocking<Unit> {
        val source = object : TestSource() {
            override fun popularMangaParse(response: Response) = MangasPage(listOf(related), false)
        }

        source.fetchRelatedMangaList(manga) shouldBe listOf(related)
        source.fetchRelatedMangaList(manga) shouldBe listOf(related)
        source.requests.get() shouldBe 2
    }

    @Test
    fun `a source with relatedMangaListParse uses it instead of popularMangaParse`() = runBlocking<Unit> {
        val source = object : TestSource() {
            override fun relatedMangaListParse(response: Response) = listOf(related)
        }

        source.fetchRelatedMangaList(manga) shouldBe listOf(related)
        source.requests.get() shouldBe 1
    }

    @Test
    fun `a source with neither has no related mangas and is only asked once`() = runBlocking<Unit> {
        // What a source built on extensions-lib 1.6 looks like: the lib has neither method
        val source = TestSource()

        source.fetchRelatedMangaList(manga).shouldBeEmpty()
        source.fetchRelatedMangaList(manga).shouldBeEmpty()
        source.requests.get() shouldBe 1
    }

    @Test
    fun `a source that can't build the request has no related mangas and makes no request`() = runBlocking<Unit> {
        val source = object : TestSource() {
            @Suppress("OVERRIDE_DEPRECATION")
            override fun mangaDetailsRequest(manga: SManga) = throw UnsupportedOperationException()
        }

        source.fetchRelatedMangaList(manga).shouldBeEmpty()
        source.requests.get() shouldBe 0
    }

    private open class TestSource : HttpSource() {
        val requests = AtomicInteger()

        override val name = "Test"
        override val lang = "en"
        override val baseUrl = "https://example.org"
        override val supportsLatest = false
        override val headers: Headers = Headers.Builder().build()
        override val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            }
            .build()
    }
}
