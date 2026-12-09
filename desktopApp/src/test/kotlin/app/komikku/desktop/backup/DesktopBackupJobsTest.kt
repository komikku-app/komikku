package app.komikku.desktop.backup

import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * 8.2 review fix: backup create / restore run in the app-lifetime [DesktopBackupJobs] (not in the screen's
 * scope, so leaving the screen does not cancel a restore halfway); the screen observes its status, one job
 * runs at a time, and an explicit cancel is reported as cancelled.
 */
class DesktopBackupJobsTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @AfterEach
    fun tearDown() = scope.cancel()

    private suspend fun DesktopBackupJobs.awaitStatus(predicate: (DesktopBackupJobs.Status) -> Boolean) =
        withTimeout(5_000) { status.first(predicate) }

    @Test
    fun `restore reports progress and completes independently of the caller`() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val log = File.createTempFile("restore", ".txt").apply {
            writeText("error one\nerror two\n")
            deleteOnExit()
        }
        val jobs = DesktopBackupJobs(
            createBackup = { target, _ -> target },
            restoreBackup = { _, _, listener ->
                listener.onRestoreProgress("Manga A", 1, 2)
                gate.await()
                listener.onRestoreComplete(1234, 2, log)
            },
            scope = scope,
        )
        // Started from a caller scope that goes away (the screen model), like navigating Back
        val caller = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Boolean>()
        caller.launch { started.complete(jobs.restore(File("backup.tachibk"), RestoreOptions())) }
        started.await() shouldBe true
        caller.cancel()

        jobs.awaitStatus { it is DesktopBackupJobs.Status.Running && it.content == "Manga A" }
        // A second job is refused while one runs
        jobs.create(File("other.tachibk"), BackupOptions()) shouldBe false

        gate.complete(Unit)
        val done = jobs.awaitStatus { it is DesktopBackupJobs.Status.Restored }
        done shouldBe DesktopBackupJobs.Status.Restored(1234, listOf("error one", "error two"), log)

        jobs.acknowledge()
        jobs.status.value shouldBe DesktopBackupJobs.Status.Idle
    }

    @Test
    fun `cancel stops the running job and is reported as cancelled`() = runBlocking<Unit> {
        val createStarted = CompletableDeferred<Unit>()
        val jobs = DesktopBackupJobs(
            createBackup = { _, _ ->
                createStarted.complete(Unit)
                awaitCancellation()
            },
            restoreBackup = { _, _, listener ->
                listener.onRestoreProgress("Manga A", 1, 10)
                awaitCancellation()
            },
            scope = scope,
        )
        jobs.restore(File("backup.tachibk"), RestoreOptions()) shouldBe true
        jobs.awaitStatus { it is DesktopBackupJobs.Status.Running && it.content == "Manga A" }
        jobs.cancel()
        jobs.awaitStatus { it is DesktopBackupJobs.Status.Cancelled } shouldBe
            DesktopBackupJobs.Status.Cancelled(DesktopBackupJobs.Kind.Restore)

        // The next job can start; creation can be cancelled too, once it runs
        jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
        withTimeout(5_000) { createStarted.await() }
        jobs.cancel()
        jobs.awaitStatus { it is DesktopBackupJobs.Status.Cancelled } shouldBe
            DesktopBackupJobs.Status.Cancelled(DesktopBackupJobs.Kind.Create)
    }

    @Test
    fun `a job cancelled before it starts running is reported as cancelled`() = runBlocking<Unit> {
        // The job's coroutine is dispatched to another thread; a cancel that reaches it before it runs must still end
        // the job as cancelled, not leave it running for ever (seen as a CI timeout of the test above)
        val bodiesRun = AtomicInteger()
        val jobs = DesktopBackupJobs(
            createBackup = { _, _ ->
                bodiesRun.incrementAndGet()
                awaitCancellation()
            },
            restoreBackup = { _, _, _ -> awaitCancellation() },
            scope = scope,
        )
        repeat(200) {
            jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
            jobs.cancel()
            jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe
                DesktopBackupJobs.Status.Cancelled(DesktopBackupJobs.Kind.Create)
        }
        // Some rounds were cancelled before their body ran, so the early path was taken
        (bodiesRun.get() < 200) shouldBe true
    }

    @Test
    fun `an automatic backup cancelled before it starts puts the previous status back`() = runBlocking<Unit> {
        val jobs = DesktopBackupJobs(
            createBackup = { file, _ -> file },
            restoreBackup = { _, _, _ -> },
            createAutomaticBackup = { awaitCancellation() },
            scope = scope,
        )
        repeat(200) {
            val run = jobs.createAutomatic().shouldNotBeNull()
            jobs.cancel()
            runCatching { run.await() }
            jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe DesktopBackupJobs.Status.Idle
        }
    }

    @Test
    fun `the slot is held until a cancelled job has completed`() = runBlocking<Unit> {
        // A cancelled job that still cleans up keeps the one-job slot: a job started then would run alongside it
        val bodyStarted = CompletableDeferred<Unit>()
        val cleanupStarted = CompletableDeferred<Unit>()
        val cleanupGate = CompletableDeferred<Unit>()
        val jobs = DesktopBackupJobs(
            createBackup = { _, _ ->
                try {
                    bodyStarted.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cleanupStarted.complete(Unit)
                        cleanupGate.await()
                    }
                }
            },
            restoreBackup = { _, _, _ -> },
            scope = scope,
        )
        jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
        withTimeout(5_000) { bodyStarted.await() }
        jobs.cancel()
        withTimeout(5_000) { cleanupStarted.await() }

        jobs.createAutomatic().shouldBeNull()
        jobs.create(File("other.tachibk"), BackupOptions()) shouldBe false
        jobs.restore(File("backup.tachibk"), RestoreOptions()) shouldBe false
        jobs.status.value.shouldBeInstanceOf<DesktopBackupJobs.Status.Running>()

        cleanupGate.complete(Unit)
        jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe
            DesktopBackupJobs.Status.Cancelled(DesktopBackupJobs.Kind.Create)
        jobs.restore(File("backup.tachibk"), RestoreOptions()) shouldBe true
    }

    @Test
    fun `once a final status is observable the next job is accepted`() = runBlocking<Unit> {
        // A caller that reacts to the final status by starting the next job must not be refused. A child coroutine
        // that outlives the body widens the window between the body's end and the job's completion
        suspend fun holdJobAfterBody() {
            CoroutineScope(currentCoroutineContext()).launch { delay(200) }
        }
        val jobs = DesktopBackupJobs(
            createBackup = { target, _ ->
                holdJobAfterBody()
                target
            },
            restoreBackup = { _, _, _ -> holdJobAfterBody() },
            createAutomaticBackup = { holdJobAfterBody() },
            scope = scope,
        )
        jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
        jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe
            DesktopBackupJobs.Status.Created(File("new.tachibk"))
        jobs.restore(File("backup.tachibk"), RestoreOptions()) shouldBe true
        jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running }
            .shouldBeInstanceOf<DesktopBackupJobs.Status.Restored>()
        jobs.acknowledge()
        jobs.createAutomatic().shouldNotBeNull()
        jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe DesktopBackupJobs.Status.Idle
        jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
        jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running }

        // The same without the widened window, many times
        val quick = DesktopBackupJobs(createBackup = { target, _ -> target }, restoreBackup = { _, _, _ -> }, scope = scope)
        repeat(200) {
            quick.create(File("new.tachibk"), BackupOptions()) shouldBe true
            quick.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe
                DesktopBackupJobs.Status.Created(File("new.tachibk"))
        }
    }

    @Test
    fun `an error in a job is reported as failed`() = runBlocking<Unit> {
        // An Error (a class the desktop runtime lacks) must not leave the status Running for ever
        val errorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
        try {
            val jobs = DesktopBackupJobs(
                createBackup = { _, _ -> throw NoClassDefFoundError("missing/Class") },
                restoreBackup = { _, _, _ -> },
                createAutomaticBackup = { throw NoClassDefFoundError("missing/Class") },
                scope = errorScope,
            )
            jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
            jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe
                DesktopBackupJobs.Status.Failed(DesktopBackupJobs.Kind.Create, "missing/Class")
            jobs.acknowledge()
            runCatching { jobs.createAutomatic().shouldNotBeNull().await() }
            jobs.awaitStatus { it !is DesktopBackupJobs.Status.Running } shouldBe DesktopBackupJobs.Status.Idle
            jobs.restore(File("backup.tachibk"), RestoreOptions()) shouldBe true
        } finally {
            errorScope.cancel()
        }
    }

    @Test
    fun `failures are reported with their message`() = runBlocking<Unit> {
        val jobs = DesktopBackupJobs(
            createBackup = { _, _ -> throw IllegalStateException("disk full") },
            restoreBackup = { _, _, _ -> },
            scope = scope,
        )
        jobs.create(File("new.tachibk"), BackupOptions()) shouldBe true
        val failed = jobs.awaitStatus { it is DesktopBackupJobs.Status.Failed }
        failed.shouldBeInstanceOf<DesktopBackupJobs.Status.Failed>().let {
            it.kind shouldBe DesktopBackupJobs.Kind.Create
            it.message shouldBe "disk full"
        }
    }
}
