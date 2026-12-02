package app.komikku.desktop.extensions

import app.komikku.desktop.di.DesktopInjekt
import app.komikku.desktop.extension.linkcheck.ExtensionHostEnvironment
import app.komikku.desktop.network.RequestRefusal
import java.io.File

/**
 * The link check's `--create-sources` on the desktop app's class path (`META-INF/services`): the app's Injekt graph
 * over the run's data folder, as extensions resolve the `Application` and the network helper when their sources are
 * created (like the self-test's extension checks). The app's HTTP client refuses every request that does not go to
 * loopback from then on ([RequestRefusal]): the check makes no request, and those of extension code are refused and
 * reported.
 */
class DesktopExtensionHostEnvironment : ExtensionHostEnvironment {
    override fun prepare(dataDir: File) {
        RequestRefusal.reason = "link check"
        DesktopInjekt.init(dataDir)
    }

    override fun refusedRequests(): List<String> = RequestRefusal.drainRefused()
}
