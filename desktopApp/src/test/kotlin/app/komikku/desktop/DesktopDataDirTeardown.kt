package app.komikku.desktop

import app.komikku.desktop.di.DesktopInjekt
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.TestInstanceFactoryContext
import org.junit.jupiter.api.extension.TestInstancePreConstructCallback

/**
 * Registered for every test class (`junit-platform.properties`, `META-INF/services`): after a class's `@AfterAll`
 * methods, and before JUnit deletes the class's `@TempDir` that [DesktopInjekt.init] was given, stops the app's delayed
 * writers into it and waits for them ([DesktopInjekt.stopDelayedWriters]). Without this the download index's
 * write a second after the last change could recreate `cache/` while the folder is deleted (`DirectoryNotEmptyException`
 * on its root, CI run 45655979842). Then closes the files the app's singletons keep open there (the database, the
 * chapter and network caches; [DesktopInjekt.closeOpenFiles]): Windows does not delete an open file (CI run
 * 46120905511). Every test class runs in its own JVM (`forkEvery = 1`).
 *
 * So a class that boots [DesktopInjekt] gives it a class-scoped folder: a `@BeforeAll` method's `@TempDir` parameter,
 * with `PER_CLASS`, which JUnit deletes after this teardown. A `@TempDir` field is a new folder for each test even in
 * `PER_CLASS`, and JUnit deletes it when the test ends, before this teardown has closed anything
 * (REVIEW_STEP_TEXT_DRAWING.md finding 16).
 *
 * Each stop is bounded by [DesktopInjekt.STOP_TIMEOUT]. A writer whose stop did not finish fails the class, naming it:
 * the folder getters no longer create folders, but such a writer can still write a file into a folder that exists, so
 * the clean-up (or the next class's data) is not safe.
 *
 * Before a class (before its test instance is constructed, too), it also installs [TestIsolation]'s guards: the test
 * JVM is not headless on a desktop, so the system browser would open (MyAnimeList login tabs opened in the default
 * browser while the tests ran). A test that reaches one fails with an `AssertionError` naming it, and after the class
 * any attempt made on any thread fails it; a test that means to open one replaces the hook with a fake for itself.
 */
class DesktopDataDirTeardown : TestInstancePreConstructCallback, BeforeAllCallback, AfterAllCallback {

    override fun preConstructTestInstance(factoryContext: TestInstanceFactoryContext, context: ExtensionContext) {
        TestIsolation.install()
    }

    override fun beforeAll(context: ExtensionContext) {
        TestIsolation.install()
    }

    override fun afterAll(context: ExtensionContext) {
        val unfinished = runBlocking { DesktopInjekt.stopDelayedWriters() }
        DesktopInjekt.closeOpenFiles()
        check(unfinished.isEmpty()) {
            "DesktopDataDirTeardown: the data folder writer(s) ${unfinished.joinToString()} of ${context.displayName} " +
                "did not stop within ${DesktopInjekt.STOP_TIMEOUT} and may still write into its data folder"
        }
        TestIsolation.check(context.displayName)
    }
}
