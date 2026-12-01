package app.komikku.desktop.platform

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.awt.Desktop
import java.awt.GraphicsEnvironment
import java.io.File
import java.net.URI

/**
 * KMK: opens URLs in the system browser (`java.awt.Desktop.browse`) and folders; `false` when there is none.
 *
 * Every way the desktop app opens a page or a folder outside itself goes through [systemBrowser] and
 * [systemFileManager] (the app's `LocalUriHandler` too, `KomikkuApp`), so tests can replace them: a test must never
 * reach the user's browser (the test JVM is not headless on a desktop, so `Desktop.browse` would really open a tab).
 * The test suite installs a guard that fails any test that does (`DesktopDataDirTeardown`).
 */
object DesktopBrowser {

    /** Opens [URI] in the system browser; `false` when there is none. Replaced in tests. */
    @Volatile
    var systemBrowser: (URI) -> Boolean = { uri ->
        if (!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(uri)
            true
        } else {
            false
        }
    }

    /** Opens a folder in the system file manager; `false` when that is not possible. Replaced in tests. */
    @Volatile
    var systemFileManager: (File) -> Boolean = { folder ->
        if (!GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            Desktop.getDesktop().open(folder)
            true
        } else {
            false
        }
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
