package app.komikku.desktop

import app.komikku.desktop.platform.DesktopBrowser
import app.komikku.desktop.updater.DesktopOs
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.awt.Desktop
import java.io.File
import kotlin.concurrent.thread

/**
 * No test reaches the user's browser or file manager: `DesktopDataDirTeardown` installs [TestIsolation]'s guards for
 * every test class (the test JVM is not headless on a desktop). Each test takes the attempts it made on purpose, so the
 * class's own check after it passes.
 */
class DesktopBrowserGuardTest {

    /** Forgets the attempt made when the class was initialized ([opensAtClassInit]), so each test counts its own. */
    @BeforeEach
    fun forgetEarlierAttempts() {
        TestIsolation.takeAttempts()
    }

    @Test
    fun `opening a page or a folder in a test fails instead of reaching the system`() {
        shouldThrow<AssertionError> { DesktopBrowser.open("https://myanimelist.net/v1/oauth2/authorize") }
            .message shouldContain "myanimelist.net"
        shouldThrow<AssertionError> { DesktopBrowser.openFolder(File(System.getProperty("komikku.dataDir"), "guard")) }
            .message shouldContain "file manager"
        TestIsolation.takeAttempts() shouldHaveSize 2
    }

    @Test
    fun `the Linux opener command is guarded too`() {
        shouldThrow<AssertionError> {
            DesktopBrowser.open("https://anilist.co/api/v2/oauth/authorize", Desktop.Action.BROWSE, headless = false, awtSupported = { false }, os = DesktopOs.Linux) {}
        }.message shouldContain "xdg-open"
        TestIsolation.takeAttempts().single() shouldContain "anilist.co"
    }

    @Test
    fun `an attempt on another thread is recorded, and fails the class after its tests`() {
        // REVIEW_STEP_ACCOUNT_CONFIRM.md F10: an AssertionError on a screen model's or the event thread only reaches
        // the uncaught-exception handler, so it would not fail the test
        val worker = thread {
            try {
                DesktopBrowser.open("https://shikimori.io/oauth/authorize")
            } catch (_: AssertionError) {
            }
        }
        worker.join(5_000)
        val attempts = TestIsolation.takeAttempts()
        attempts.single() shouldContain "shikimori.io"

        TestIsolation.check("this class")
        shouldThrow<AssertionError> {
            runCatching { DesktopBrowser.open("https://bgm.tv/oauth/authorize") }
            TestIsolation.check("this class")
        }.message shouldContain "bgm.tv"
        TestIsolation.takeAttempts() shouldBe emptyList()
    }

    companion object {
        /** Runs when the class is initialized, after the guards were installed before the test instance was built. */
        private val opensAtClassInit = runCatching { DesktopBrowser.open("https://kitsu.app/") }
    }

    @Test
    fun `a page opened while the test class is set up is guarded`() {
        (opensAtClassInit.exceptionOrNull() is AssertionError) shouldBe true
    }
}
