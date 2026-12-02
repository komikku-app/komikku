package app.komikku.desktop.platform

import app.komikku.desktop.updater.DesktopOs
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.awt.Desktop
import java.util.concurrent.CopyOnWriteArrayList

/**
 * REVIEW_STEP_ACCOUNT_CONFIRM.md F9: on Linux desktops where AWT cannot browse (KDE, Wayland without the GNOME
 * libraries), pages and folders open with `xdg-open`, as Compose's own `UriHandler` does, the address one argument.
 * The command goes to a fake ([DesktopBrowser.systemCommand]); nothing is run.
 */
class DesktopBrowserTest {

    private val commands = CopyOnWriteArrayList<List<String>>()
    private val guard = DesktopBrowser.systemCommand

    @AfterEach
    fun restoreGuard() {
        DesktopBrowser.systemCommand = guard
    }

    private fun open(target: String, os: DesktopOs, headless: Boolean = false, accepted: Boolean = true): Boolean {
        DesktopBrowser.systemCommand = { command ->
            commands += command
            accepted
        }
        return DesktopBrowser.open(target, Desktop.Action.BROWSE, headless = headless, awtSupported = { false }, os = os) {
            error("AWT cannot browse here")
        }
    }

    @Test
    fun `without AWT browsing, Linux opens the address with xdg-open as one argument`() {
        val address = "https://tracker.invalid/oauth?a=1&b=two words;\$(touch x)"
        open(address, DesktopOs.Linux) shouldBe true
        commands.single() shouldBe listOf("xdg-open", address)
        // xdg-open failed: no browser opened
        open("https://tracker.invalid/", DesktopOs.Linux, accepted = false) shouldBe false
    }

    @Test
    fun `without AWT browsing, macOS and Windows have no fallback, and a headless JVM opens nothing`() {
        open("https://tracker.invalid/", DesktopOs.MacOs) shouldBe false
        open("https://tracker.invalid/", DesktopOs.Windows) shouldBe false
        open("https://tracker.invalid/", DesktopOs.Linux, headless = true) shouldBe false
        commands shouldBe emptyList()
    }
}
