package eu.kanade.domain.manga.interactor

import android.util.Log
import eu.kanade.tachiyomi.source.PagePreviewSource
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

class GetPagePreviewsTest {

    @BeforeEach
    fun setUp() {
        // XLog isn't set up in unit tests, so logging the source's Error falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `an Error from the source is returned as the failure and logged`() = runBlocking<Unit> {
        // Like an extension calling TODO()
        val error = NotImplementedError("page previews")
        val source = mockk<PagePreviewSource> {
            every { id } returns 1L
            every { name } returns "Source"
            every { lang } returns "en"
            coEvery { getPagePreviewList(any(), any(), any()) } throws error
        }
        val getPagePreviews = GetPagePreviews(
            pagePreviewCache = mockk { every { getPageListFromCache(any(), any(), any()) } throws IOException("not cached") },
            getChaptersByMangaId = mockk { coEvery { await(any(), any()) } returns emptyList() },
        )

        getPagePreviews.await(Manga.create().copy(id = 1L), source, page = 1)
            .shouldBeInstanceOf<GetPagePreviews.Result.Error>()
            .error shouldBe error
        verify { Log.println(Log.ERROR, any(), match { it.startsWith("Page previews failed in ") }) }
    }
}
