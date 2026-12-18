package eu.kanade.tachiyomi.ui.webview

import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.maps.shouldBeEmpty
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

class WebViewScreenModelTest {

    @Test
    fun `a source whose headers throw an Error opens the page without them`() {
        // Like an extension calling TODO() in headersBuilder()
        val source = mockk<HttpSource> { every { headers } throws NotImplementedError("headers") }

        val model = WebViewScreenModel(
            sourceId = SOURCE_ID,
            sourceManager = mockk { every { get(SOURCE_ID) } returns source },
            network = mockk(),
        )

        model.headers.shouldBeEmpty()
    }

    private companion object {
        const val SOURCE_ID = 1L
    }
}
