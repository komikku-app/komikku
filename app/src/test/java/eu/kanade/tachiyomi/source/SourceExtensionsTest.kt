package eu.kanade.tachiyomi.source

import android.util.Log
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SourceExtensionsTest {

    @BeforeEach
    fun setUp() {
        // XLog isn't set up in unit tests, so logging the extension's failure falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `the source's filters are returned as they are`() {
        val filters = FilterList(Filter.Header("header"))
        val source = mockk<Source> { every { getFilterList() } returns filters }

        // FilterList.equals() is always false
        source.getFilterListOrEmpty() shouldBeSameInstanceAs filters
    }

    @Test
    fun `an extension that throws an Error building its filters gets none and is logged`() {
        val source = mockk<Source> {
            every { id } returns 1L
            every { name } returns "Source"
            every { lang } returns "en"
            // Like an extension calling TODO()
            every { getFilterList() } throws NotImplementedError("filters")
        }

        source.getFilterListOrEmpty().shouldBeEmpty()
        verify { Log.println(Log.ERROR, any(), match { it.startsWith("Failed to get the filters of ") }) }
    }

    @Test
    fun `the source's URLs are returned as they are`() {
        val source = mockk<HttpSource> {
            every { baseUrl } returns "https://example.com"
            every { getHomeUrl() } returns "https://example.com/home"
        }

        source.baseUrlOrNull() shouldBe "https://example.com"
        source.getHomeUrlOrNull() shouldBe "https://example.com/home"
    }

    @Test
    fun `an extension that throws an Error giving its URLs gets none and is logged`() {
        val source = mockk<HttpSource> {
            every { id } returns 1L
            every { name } returns "Source"
            every { lang } returns "en"
            every { baseUrl } throws NotImplementedError("baseUrl")
            every { getHomeUrl() } throws NotImplementedError("getHomeUrl")
        }

        source.baseUrlOrNull().shouldBeNull()
        source.getHomeUrlOrNull().shouldBeNull()
        verify { Log.println(Log.ERROR, any(), match { it.startsWith("Failed to get the URL of ") }) }
        verify { Log.println(Log.ERROR, any(), match { it.startsWith("Failed to get the home page URL of ") }) }
    }
}
