package exh.ui.smartsearch

import android.util.Log
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.ui.browse.source.SourcesScreen
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class SmartSearchScreenModelTest {

    @BeforeEach
    fun setUp() {
        // screenModelScope runs on the main dispatcher
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // XLog isn't set up in unit tests, so logging the source's Error falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
        Dispatchers.resetMain()
    }

    @Test
    fun `a search that throws an Error shows as failed and is logged`() = runBlocking<Unit> {
        val source = mockk<Source> {
            every { id } returns SOURCE_ID
            every { name } returns "Source"
            every { lang } returns "en"
            every { getFilterList() } returns FilterList()
            // Like an extension calling TODO()
            coEvery { getSearchManga(any(), any(), any()) } throws NotImplementedError("search")
        }

        val model = SmartSearchScreenModel(
            sourceId = SOURCE_ID,
            config = SourcesScreen.SmartSearchConfig("Some title"),
            networkToLocalManga = mockk(),
            sourceManager = mockk { every { getOrStub(SOURCE_ID) } returns source },
        )

        withTimeout(10.seconds) { model.state.first { it != null } } shouldBe
            SmartSearchScreenModel.SearchResults.Error
        verify { Log.println(Log.ERROR, any(), match { it.startsWith("Smart search failed in ") }) }
    }

    private companion object {
        const val SOURCE_ID = 1L
    }
}
