package app.komikku.desktop

import app.komikku.desktop.di.DesktopInjekt
import app.komikku.desktop.platform.DesktopBrowser
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * Registered for every test class (`junit-platform.properties`, `META-INF/services`): after a class's `@AfterAll`
 * methods, and before JUnit deletes the class's `@TempDir` that [DesktopInjekt.init] was given, stops the app's delayed
 * writers into it and waits for them ([DesktopInjekt.stopDelayedWriters]). Without this the download index's
 * write a second after the last change could recreate `cache/` while the folder is deleted (`DirectoryNotEmptyException`
 * on its root, CI run 45655979842). Then closes the files the app's singletons keep open there (the database, the
 * chapter and network caches; [DesktopInjekt.closeOpenFiles]): Windows does not delete an open file (CI run
 * 46120905511). Classes that boot [DesktopInjekt] are `PER_CLASS` and run in their own JVM.
 *
 * Each stop is bounded by [DesktopInjekt.STOP_TIMEOUT]. A writer whose stop did not finish fails the class, naming it:
 * the folder getters no longer create folders, but such a writer can still write a file into a folder that exists, so
 * the clean-up (or the next class's data) is not safe.
 *
 * Before a class, it also makes the system browser and file manager unreachable ([DesktopBrowser]): the test JVM is
 * not headless on a desktop, so the system browser would open (MyAnimeList login tabs opened in the default browser
 * while the tests ran). A test that does fails with an `AssertionError` naming the address; a
 * test that means to open one replaces the hook with a fake for itself.
 */
class DesktopDataDirTeardown : BeforeAllCallback, AfterAllCallback {

    override fun beforeAll(context: ExtensionContext) {
        DesktopBrowser.systemBrowser = { uri -> throw AssertionError("A test tried to open $uri in the system browser") }
        DesktopBrowser.systemFileManager = { folder -> throw AssertionError("A test tried to open $folder in the file manager") }
        DesktopBrowser.systemCommand = { command -> throw AssertionError("A test tried to run ${command.first()} to open ${command.drop(1)}") }
    }

    override fun afterAll(context: ExtensionContext) {
        val unfinished = runBlocking { DesktopInjekt.stopDelayedWriters() }
        DesktopInjekt.closeOpenFiles()
        check(unfinished.isEmpty()) {
            "DesktopDataDirTeardown: the data folder writer(s) ${unfinished.joinToString()} of ${context.displayName} " +
                "did not stop within ${DesktopInjekt.STOP_TIMEOUT} and may still write into its data folder"
        }
    }
}
