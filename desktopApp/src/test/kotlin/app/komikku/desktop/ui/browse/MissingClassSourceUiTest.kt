package app.komikku.desktop.ui.browse

import android.app.Application
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.komikku.desktop.KomikkuApp
import app.komikku.desktop.di.DesktopInjekt
import app.komikku.desktop.extension.ExtensionPackageResult
import app.komikku.desktop.extension.ExtensionRuntime
import app.komikku.desktop.extension.testing.FixtureApk
import app.komikku.desktop.extension.testing.FixtureClasses
import app.komikku.desktop.extension.testing.TestSigningKey
import app.komikku.desktop.extensions.MissingOnDesktop
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.CatalogueSource
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * INSTRUCTION 037 (master #2068 on desktop), end to end: a converted APK extension, loaded through the real
 * [ExtensionRuntime] (dex → jar → its own class loader), whose `getPopularManga` and `getSearchManga` reach an Android
 * class the compat layer does not have, so the JVM throws `NoClassDefFoundError` (an `Error`, not an `Exception`) at
 * run time. Browsing it and a global search that includes it show the source as failed, in one line naming the missing
 * class, and the app keeps running: the other source's results still show and the window still works.
 */
@OptIn(ExperimentalTestApi::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MissingClassSourceUiTest {

    private lateinit var app: Application
    private lateinit var runtime: ExtensionRuntime
    private lateinit var broken: CatalogueSource

    @BeforeAll
    fun boot(@TempDir dir: File) {
        app = DesktopInjekt.init(File(dir, "data"))
        val work = File(dir, "work").apply { mkdirs() }
        val jar = File(work, "classes.jar")
        FixtureClasses.jar(
            jar,
            mapOf(
                SOURCE_CLASS to FixtureClasses.catalogueSourceCalling(
                    SOURCE_CLASS,
                    id = BROKEN,
                    name = BROKEN_NAME,
                    missingCall = MISSING_CLASS to "touch",
                ),
            ),
        )
        val apk = File(work, "missing-class.apk")
        FixtureApk(
            packageName = PACKAGE,
            sourceClass = ".MissingClassSource",
            dex = FixtureClasses.dex(jar, work),
        ).writeSigned(apk, TestSigningKey.ec("Missing class fixture"))
        runtime = ExtensionRuntime(File(dir, "extensions"))
        val extension = runtime.inspect(apk).shouldBeInstanceOf<ExtensionPackageResult.Valid>().extension
        broken = runtime.load(extension).sources.single().shouldBeInstanceOf<CatalogueSource>()

        Injekt.addSingletonFactory<SourceManager> {
            FixedSourceManager(listOf(broken, SimpleSearchSource(id = WORKING, name = WORKING_NAME)))
        }
        Injekt.get<SourcePreferences>().enabledLanguages.set(setOf("all", "en"))
    }

    private val missingMessage: String
        get() = app.stringResource(KMR.strings.desktop_source_needs_missing, MISSING_CLASS.replace('/', '.'))

    private fun ComposeUiTest.waitForText(text: String, timeoutMillis: Long = 20_000) {
        waitUntil(timeoutMillis = timeoutMillis) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `the fixture fails with an Error at run time, which names the missing class`() {
        val error = assertThrows<NoClassDefFoundError> { runBlocking { broken.getPopularManga(1) } }
        MissingOnDesktop.of(error) shouldBe MISSING_CLASS.replace('/', '.')
    }

    @Test
    fun `browsing the source shows it failed, naming the missing class, and the app goes on`() =
        runDesktopComposeUiTest(width = 1280, height = 1000) {
            setContent { KomikkuApp(context = app) }

            onNodeWithText(MR.strings.browse.localized()).performClick()
            waitForText(BROKEN_NAME)
            onNodeWithText(BROKEN_NAME).performClick()
            waitForText(missingMessage)
            onAllNodesWithText("NoClassDefFoundError", substring = true).fetchSemanticsNodes().isEmpty() shouldBe true

            // Still running: back to the list and into the other source
            onNodeWithContentDescription(MR.strings.action_bar_up_description.localized()).performClick()
            waitForText(WORKING_NAME)
            onNodeWithText(WORKING_NAME).performClick()
            waitForText("$WORKING_NAME popular")
        }

    @Test
    fun `a global search shows the source as failed, naming the missing class, and the others' results`() =
        runDesktopComposeUiTest(width = 1280, height = 1000) {
            setContent { KomikkuApp(context = app) }

            onNodeWithText(MR.strings.browse.localized()).performClick()
            waitForText(BROKEN_NAME)
            onNodeWithContentDescription(MR.strings.action_global_search.localized()).performClick()
            waitForText(MR.strings.has_results.localized())
            onNode(hasSetTextAction()).performTextInput("abc")
            onNodeWithContentDescription(MR.strings.action_search.localized()).performClick()

            waitForText("$WORKING_NAME abc")
            waitForText(missingMessage)
            onNode(hasText(missingMessage, substring = true) and hasAnyAncestor(hasTestTag("global-search-source-$BROKEN")))
                .assertExists()
        }

    private companion object {
        const val PACKAGE = "eu.kanade.tachiyomi.extension.en.missingclass"
        const val SOURCE_CLASS = "eu/kanade/tachiyomi/extension/en/missingclass/MissingClassSource"

        /** An Android class the compat layer does not have (and that no test class provides). */
        const val MISSING_CLASS = "android/gesture/GestureLibraries"
        const val BROKEN = 4545L
        const val BROKEN_NAME = "Missing class source"
        const val WORKING = 4546L
        const val WORKING_NAME = "Working source"
    }
}
