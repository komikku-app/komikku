package app.komikku.desktop

import app.komikku.desktop.notification.NotificationCommands
import app.komikku.desktop.notification.SystemTrayHook
import app.komikku.desktop.notification.TrayBackend
import app.komikku.desktop.notification.TrayMenu
import app.komikku.desktop.platform.AwtFileDialogs
import app.komikku.desktop.platform.DesktopBrowser
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/**
 * No desktop test may reach anything outside its temporary folder and loopback (ANSWER 022): [install] replaces every
 * hook through which the app reaches the user's system with a guard. A guard records the attempt and throws an
 * `AssertionError` naming it: the test fails at once when the attempt is made on its own thread, and
 * [DesktopDataDirTeardown] fails the class after its last test in any case, so an attempt made on another thread (a
 * screen model's coroutine, the AWT event thread), whose error only reaches the uncaught-exception handler, fails it
 * too (REVIEW_STEP_ACCOUNT_CONFIRM.md F10). A test that means to reach one replaces that hook with a fake for itself.
 *
 * Guarded:
 * - the system browser, the file manager and the Linux opener command ([DesktopBrowser]);
 * - system notifications: `osascript`, `notify-send` and `gdbus` ([NotificationCommands]);
 * - the system tray ([SystemTrayHook]: adding an icon, which also carries the tray's notifications);
 * - native file dialogs ([AwtFileDialogs.beforeOpen]);
 * - the system clipboard: the test JVM must be headless ([requireHeadless]). AWT has no system clipboard then
 *   (`Toolkit.getSystemClipboard` throws `HeadlessException`), and Compose's own `LocalClipboardManager` /
 *   `LocalClipboard` fall back to an in-memory clipboard on that exception, so no test reads or writes the user's
 *   clipboard; a test that needs to see what the app copies provides [MemoryClipboardManager] for itself
 *   (`ClipboardGuardTest`);
 * - the network outside loopback: the JVM's default [ProxySelector], which OkHttp (every client built without its own
 *   proxy settings), `HttpURLConnection` and the JDK's HTTP client ask before connecting, so it fails before any DNS
 *   lookup or connection.
 *
 * The app keeps nothing in a keychain or credential store, so there is none to guard.
 */
object TestIsolation {

    private val attempts = CopyOnWriteArrayList<String>()

    @Volatile
    private var installed = false

    /** Records [what] a test tried and fails it. */
    fun blocked(what: String): Nothing {
        attempts += what
        throw AssertionError("A test tried to $what")
    }

    /**
     * Installs the guards, once per test JVM (each test class runs in its own): before the test instance is constructed
     * or the class's `@BeforeAll` runs, so a `PER_CLASS` constructor and a companion object's `init` are guarded too.
     */
    @Synchronized
    fun install() {
        if (installed) return
        installed = true
        requireHeadless()
        DesktopBrowser.systemBrowser = { uri -> blocked("open $uri in the system browser") }
        DesktopBrowser.systemFileManager = { folder -> blocked("open $folder in the file manager") }
        DesktopBrowser.systemCommand = { command -> blocked("run ${command.first()} to open ${command.drop(1).joinToString(" ")}") }
        NotificationCommands.runner = { command, _ -> blocked("post a system notification with ${command.first()}") }
        SystemTrayHook.backend = ::GuardedTray
        AwtFileDialogs.beforeOpen = { title -> blocked("open the native file dialog \"$title\"") }
        ProxySelector.setDefault(LoopbackOnly)
    }

    /**
     * Makes the test JVM headless (Gradle's test tasks already pass `-Djava.awt.headless=true`; a runner that does not,
     * an IDE's, gets it here, before anything has started AWT) and fails when it is not: a toolkit would give the tests
     * the user's system clipboard, Dock icon and focus.
     */
    private fun requireHeadless() {
        if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true")
        check(GraphicsEnvironment.isHeadless()) {
            "The test JVM is not headless (java.awt.headless=${System.getProperty("java.awt.headless")}): a test could reach " +
                "the user's system clipboard; run the tests with -Djava.awt.headless=true (the Gradle test tasks do)"
        }
    }

    /** Whether [host] is loopback, without a DNS lookup: `localhost` or a loopback IP literal. */
    fun isLoopback(host: String?): Boolean {
        val name = host?.removePrefix("[")?.removeSuffix("]")?.lowercase() ?: return false
        if (name == "localhost" || name.endsWith(".localhost")) return true
        val literal = IPV4.matches(name) || ':' in name
        return literal && runCatching { InetAddress.getByName(name).isLoopbackAddress }.getOrDefault(false)
    }

    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    /** Connects loopback addresses directly and refuses everything else. */
    private object LoopbackOnly : ProxySelector() {
        override fun select(uri: URI): List<Proxy> {
            if (!isLoopback(uri.host)) blocked("connect to ${uri.scheme}://${uri.host} outside loopback")
            return listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, address: SocketAddress?, failure: IOException?) = Unit
    }

    /** A tray that is there when the real one would be ([traySupported]), and refuses every icon. */
    private class GuardedTray(private val traySupported: () -> Boolean) : TrayBackend {
        override fun isSupported(): Boolean = traySupported()

        override fun add(image: Image, autoSize: Boolean, tooltip: String, menu: TrayMenu?, onAction: () -> Unit): TrayBackend.Icon =
            blocked("put an icon in the system tray")

        override fun <T> serialized(block: () -> T): T = block()
    }

    /** The attempts recorded so far, forgotten: for the tests of the guards themselves, which make attempts on purpose. */
    fun takeAttempts(): List<String> = synchronized(attempts) { attempts.toList().also { attempts.clear() } }

    /** Fails when a test of [owner] tried to reach the system, on any thread. */
    fun check(owner: String) {
        val made = takeAttempts()
        if (made.isNotEmpty()) {
            throw AssertionError("A test of $owner tried to reach the system outside its folder: ${made.joinToString("; ")}")
        }
    }
}
