package app.komikku.desktop.platform

import androidx.compose.ui.platform.UriHandler
import app.komikku.desktop.updater.DesktopOs
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * KMK: opens URLs in the system browser (`java.awt.Desktop.browse`) and folders; `false` when there is none.
 *
 * Every way the desktop app opens a page or a folder outside itself goes through [systemBrowser] and
 * [systemFileManager] (Compose's `LocalUriHandler` too, through [uriHandler], which `DesktopTheme` provides to every
 * window), so tests can replace them: a test must never reach the user's browser (the test JVM is not headless on a
 * desktop, so the system browser would open). On Linux desktops where AWT cannot browse (common on KDE and on Wayland
 * sessions without the GNOME libraries), they fall back to `xdg-open` through [systemCommand], as Compose's own
 * `UriHandler` does. The test suite installs a guard on all three that fails any test that reaches one
 * (`DesktopDataDirTeardown`).
 */
object DesktopBrowser {

    /** How long `xdg-open` is given to say whether it opened the address; one that runs on is taken as opening it. */
    private const val OPEN_WAIT_SECONDS = 5L

    /** Opens [URI] in the system browser; `false` when there is none. Replaced in tests. */
    @Volatile
    var systemBrowser: (URI) -> Boolean = { uri -> open(uri.toString(), Desktop.Action.BROWSE) { browse(uri) } }

    /** Opens a folder in the system file manager; `false` when that is not possible. Replaced in tests. */
    @Volatile
    var systemFileManager: (File) -> Boolean = { folder -> open(folder.absolutePath, Desktop.Action.OPEN) { open(folder) } }

    /**
     * Runs an opener command (`xdg-open <address>`): each element one argument, never through a shell. `true` when it
     * exited with 0 or still runs after a few seconds (a generic `xdg-open` runs the browser itself). Replaced in tests.
     */
    @Volatile
    var systemCommand: (List<String>) -> Boolean = ::runOpener

    /** Compose's `LocalUriHandler` for the app's windows: links of borrowed screens (`LinkIcon`) open through [open]. */
    val uriHandler: UriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            open(uri)
        }
    }

    /**
     * Opens [target] with AWT's [action] when this desktop supports it ([awtOpen]), otherwise on Linux with `xdg-open`
     * ([systemCommand], REVIEW_STEP_ACCOUNT_CONFIRM.md F9); `false` elsewhere and when headless.
     */
    internal fun open(
        target: String,
        action: Desktop.Action,
        headless: Boolean = GraphicsEnvironment.isHeadless(),
        awtSupported: () -> Boolean = { Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(action) },
        os: DesktopOs = DesktopOs.current(),
        awtOpen: Desktop.() -> Unit,
    ): Boolean = when {
        headless -> false
        awtSupported() -> {
            Desktop.getDesktop().awtOpen()
            true
        }
        os == DesktopOs.Linux -> systemCommand(listOf("xdg-open", target))
        else -> false
    }

    private fun runOpener(command: List<String>): Boolean {
        val process = try {
            ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "Could not run ${command.first()}" }
            return false
        }
        if (!process.waitFor(OPEN_WAIT_SECONDS, TimeUnit.SECONDS)) return true
        val exit = process.exitValue()
        if (exit != 0) logcat(LogPriority.WARN) { "${command.first()} exited with $exit" }
        return exit == 0
    }

    fun open(url: String): Boolean = try {
        systemBrowser(URI(url))
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Could not open $url" }
        false
    }

    /** Opens [folder] in the system file manager (`java.awt.Desktop.open`, P12); `false` when that is not possible. */
    fun openFolder(folder: File): Boolean = try {
        folder.mkdirs()
        systemFileManager(folder)
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Could not open $folder" }
        false
    }
}
