package app.komikku.desktop

import app.komikku.desktop.platform.DesktopBrowser
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.File

/**
 * No test reaches the user's browser or file manager: `DesktopDataDirTeardown` replaces [DesktopBrowser]'s openers for
 * every test class with a guard that fails the test (the test JVM is not headless on a desktop).
 */
class DesktopBrowserGuardTest {

    @Test
    fun `opening a page or a folder in a test fails instead of reaching the system`() {
        shouldThrow<AssertionError> { DesktopBrowser.open("https://myanimelist.net/v1/oauth2/authorize") }
            .message shouldContain "myanimelist.net"
        shouldThrow<AssertionError> { DesktopBrowser.openFolder(File(System.getProperty("komikku.dataDir"), "guard")) }
            .message shouldContain "file manager"
    }
}
