package tachiyomi.data.source

import android.util.Log
import androidx.paging.PagingSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.MangasPage
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SourcePagingSourceTest {

    @BeforeEach
    fun setUp() {
        // XLog isn't set up in unit tests, so logging the failed page falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `an Error from the extension is the page's error instead of a crash`() = runBlocking<Unit> {
        // Like an extension calling TODO() in getPopularManga
        val error = NotImplementedError("popular manga")
        val pagingSource = object : BaseSourcePagingSource(source = mockk<Source>(), networkToLocalManga = mockk()) {
            override suspend fun requestNextPage(currentPage: Int): MangasPage = throw error
        }

        val result = pagingSource.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false),
        )

        result.shouldBeInstanceOf<PagingSource.LoadResult.Error<*, *>>().throwable shouldBe error
    }
}
