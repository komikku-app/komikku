package app.komikku.desktop.ui.browse

import android.app.Application
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.komikku.desktop.KomikkuApp
import app.komikku.desktop.di.DesktopInjekt
import eu.kanade.domain.source.service.SourcePreferences
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * master #2068 on desktop: an extension that throws a `CancellationException` itself (its own `withTimeout` firing)
 * is the source's failure, not the screen's own cancellation. Opening the source shows its feed, whose popular row
 * calls `getPopularManga`: rethrowing every `CancellationException` ended the row's coroutine without an error and
 * left the row loading forever (this test then times out).
 */
@OptIn(ExperimentalTestApi::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExtensionCancellationUiTest {

    private lateinit var app: Application

    @BeforeAll
    fun boot(@TempDir dir: File) {
        app = DesktopInjekt.init(File(dir, "data"))
        Injekt.addSingletonFactory<SourceManager> {
            FixedSourceManager(
                listOf(
                    SimpleSearchSource(id = TIMING_OUT, name = TIMING_OUT_NAME, popularFailure = { CancellationException(TIMEOUT) }),
                    SimpleSearchSource(id = WORKING, name = WORKING_NAME),
                ),
            )
        }
        Injekt.get<SourcePreferences>().enabledLanguages.set(setOf("all", "en"))
    }

    private fun ComposeUiTest.waitForText(text: String, timeoutMillis: Long = 20_000) {
        waitUntil(timeoutMillis = timeoutMillis) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `browsing a source whose extension cancels itself shows its error, and the app goes on`() =
        runDesktopComposeUiTest(width = 1280, height = 1000) {
            setContent { KomikkuApp(context = app) }

            onNodeWithText(MR.strings.browse.localized()).performClick()
            waitForText(TIMING_OUT_NAME)
            onNodeWithText(TIMING_OUT_NAME).performClick()
            waitForText(TIMEOUT)

            onNodeWithContentDescription(MR.strings.action_bar_up_description.localized()).performClick()
            waitForText(WORKING_NAME)
            onNodeWithText(WORKING_NAME).performClick()
            waitForText("$WORKING_NAME popular")
        }

    private companion object {
        const val TIMING_OUT = 4547L
        const val TIMING_OUT_NAME = "Timing out source"
        const val TIMEOUT = "The source timed out"
        const val WORKING = 4548L
        const val WORKING_NAME = "Working source"
    }
}
