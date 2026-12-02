package app.komikku.desktop

import app.komikku.desktop.notification.DesktopNotification
import app.komikku.desktop.notification.DesktopTray
import app.komikku.desktop.notification.MacOsNotifier
import app.komikku.desktop.notification.runNotificationCommand
import app.komikku.desktop.platform.AwtFileDialogs
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * ANSWER 022: no desktop test reaches anything outside its temporary folder and loopback. Each guard of
 * [TestIsolation] refuses and records its attempt; each test takes the attempts it made on purpose, so the class's own
 * check after it (`DesktopDataDirTeardown`) passes. Nothing here reaches the system: every attempt is refused first.
 */
class TestIsolationTest {

    @BeforeEach
    fun forgetEarlierAttempts() {
        TestIsolation.takeAttempts()
    }

    private fun awaitAttempt(): String {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            TestIsolation.takeAttempts().firstOrNull()?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("No attempt recorded")
    }

    @Test
    fun `a system notification command is refused`() {
        shouldThrow<AssertionError> { runNotificationCommand(listOf("notify-send", "Komikku", "test"), 1) }
            .message shouldContain "notify-send"
        TestIsolation.takeAttempts().single() shouldContain "notification"

        // macOS's notifier runs osascript on its own thread: recorded there, so the class fails after its tests
        val notification = DesktopNotification(DesktopNotification.Channel.Common, "Komikku", "test")
        MacOsNotifier().show(notification) shouldBe true
        awaitAttempt() shouldContain "osascript"
    }

    @Test
    fun `an icon in the system tray is refused`() {
        DesktopTray(traySupported = { true }, macOs = false).install("Open", "Exit", onOpen = {}, onExit = {}) shouldBe false
        TestIsolation.takeAttempts().single() shouldContain "system tray"
        // Where the tray is not supported, nothing is tried
        DesktopTray(traySupported = { false }, macOs = false).install("Open", "Exit", onOpen = {}, onExit = {}) shouldBe false
        TestIsolation.takeAttempts().shouldBeEmpty()
    }

    @Test
    fun `a native file dialog is refused`() {
        shouldThrow<AssertionError> { AwtFileDialogs().openFile("Pick a backup", null, setOf("tachibk")) }
            .message shouldContain "Pick a backup"
        shouldThrow<AssertionError> { AwtFileDialogs().chooseDirectory("Pick a folder", null) }
        TestIsolation.takeAttempts().size shouldBe 2
    }
}
