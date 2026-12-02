package app.komikku.desktop

import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.awt.GraphicsEnvironment
import java.awt.HeadlessException
import java.awt.Toolkit

/**
 * ANSWER 024: no test reads or writes the user's system clipboard. The one place the app uses a clipboard
 * (`MigrateSourcePane`, a long press copies the source id) reads Compose's `LocalClipboardManager`, which on a desktop is
 * the system clipboard; what keeps tests away from it is the headless test JVM ([TestIsolation]), checked here from the
 * three sides a test could reach it by.
 */
@OptIn(ExperimentalTestApi::class)
class ClipboardGuardTest {

    @Test
    fun `the test JVM is headless, so AWT has no system clipboard`() {
        GraphicsEnvironment.isHeadless() shouldBe true
        // A test (or app code) that went to AWT directly fails here instead of reading the user's clipboard
        shouldThrow<HeadlessException> { Toolkit.getDefaultToolkit().systemClipboard }
    }

    @Test
    fun `Compose's clipboard in a test scene works without a toolkit and does not fail the test`() = runDesktopComposeUiTest {
        var failure: Throwable? = null
        setContent {
            val manager = LocalClipboardManager.current
            // Without a toolkit Compose falls back to a clipboard of its own, which never is the system's: copying and
            // pasting (a long press, Ctrl+C / Ctrl+V in a text field) neither throws nor leaves the JVM
            failure = runCatching {
                manager.setText(AnnotatedString("komikku clipboard guard"))
                manager.getText()
            }.exceptionOrNull()
        }
        waitForIdle()
        failure shouldBe null
    }

    @Test
    fun `a test clipboard keeps what the app copies inside the test`() {
        val clipboard = MemoryClipboardManager()
        clipboard.getText() shouldBe null
        clipboard.setText(AnnotatedString("42"))
        clipboard.getText()?.text shouldBe "42"
    }
}
