package app.komikku.desktop.backup

import app.komikku.shared.backup.BackupProgressListener
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File

/**
 * KMK: app-lifetime runner for creating and restoring backups, the desktop counterpart of Android's
 * `BackupCreateJob` / `BackupRestoreJob` (WorkManager). The work runs in this object's own scope, so
 * leaving the "Data and storage" screen does not cancel it halfway; the screen observes [status]. One job
 * runs at a time. [cancel] stops the running job, which ends as [Status.Cancelled] (Android: the restore
 * notification's cancel action).
 */
class DesktopBackupJobs(
    private val createBackup: suspend (target: File, options: BackupOptions) -> File,
    private val restoreBackup: suspend (file: File, options: RestoreOptions, listener: BackupProgressListener) -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** P3: Android's automatic backup (`BackupCreator(isAutoBackup = true)`), see [createAutomatic]. */
    private val createAutomaticBackup: suspend () -> Unit = {},
) {

    constructor(service: DesktopBackupService) : this(
        createBackup = { target, options -> service.create(target, options) },
        restoreBackup = { file, options, listener -> service.restore(file, options, listener) },
        createAutomaticBackup = { service.createAutomatic() },
    )

    enum class Kind { Create, Restore }

    sealed interface Status {
        data object Idle : Status

        data class Running(val kind: Kind, val content: String = "", val progress: Int = 0, val max: Int = 0) : Status

        data class Created(val file: File) : Status

        data class Restored(val timeMillis: Long, val errors: List<String>, val log: File?) : Status

        data class Failed(val kind: Kind, val message: String?) : Status

        data class Cancelled(val kind: Kind) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    private var job: Job? = null

    /** Starts writing a backup of [options] to [target]; `false` when another job is running. */
    fun create(target: File, options: BackupOptions): Boolean = start(Kind.Create) {
        Status.Created(createBackup(target, options))
    }

    /** Starts restoring [file]; `false` when another job is running. */
    fun restore(file: File, options: RestoreOptions): Boolean = start(Kind.Restore) {
        var completed: Status.Restored? = null
        val listener = object : BackupProgressListener {
            override fun onRestoreProgress(content: String, progress: Int, max: Int) {
                _status.update { if (it is Status.Running && it.kind == Kind.Restore) Status.Running(Kind.Restore, content, progress, max) else it }
            }

            override fun onRestoreComplete(timeMillis: Long, errorCount: Int, errorLog: File?) {
                val errors = errorLog?.takeIf { it.isFile }?.readLines().orEmpty()
                completed = Status.Restored(timeMillis, errors, errorLog)
            }
        }
        restoreBackup(file, options, listener)
        completed ?: Status.Restored(0, emptyList(), null)
    }

    /**
     * Starts an automatic backup (the scheduler, P3) in the same one-job slot; `null` when another job runs (Android's
     * automatic backup retries while a restore runs). Like Android it reports no result: while it runs [status] is
     * [Status.Running] (the screen's buttons are disabled, it can be cancelled), afterwards the previous status is back.
     * The result completes with whether a backup was written.
     */
    @Synchronized
    fun createAutomatic(): Deferred<Boolean>? {
        if (isBusy()) return null
        val previous = _status.value
        val running = Status.Running(Kind.Create)
        _status.value = running
        val result = scope.async {
            try {
                createAutomaticBackup()
                true
            } catch (_: CancellationException) {
                false
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                false
            } finally {
                _status.compareAndSet(running, previous)
            }
        }
        job = result
        // A cancel before the coroutine starts skips its finally: put the previous status back here
        result.invokeOnCompletion { cause ->
            if (cause !is CancellationException) return@invokeOnCompletion
            synchronized(this) { if (job === result) _status.compareAndSet(running, previous) }
        }
        return result
    }

    /** Cancels the running job (reported as [Status.Cancelled]). */
    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    /**
     * App exit: cancels the running job and waits for its end (the creators write a temporary file that a cancelled run
     * removes, a restore stops between entries); the caller bounds the wait.
     */
    suspend fun cancelAndJoin() {
        val running = synchronized(this) { job?.apply { cancel() } }
        running?.join()
    }

    /** Clears a finished job's result (the screen dismissed it); a running job is left alone. */
    fun acknowledge() = _status.update { if (it is Status.Running) it else Status.Idle }

    /**
     * One job at a time, until it has completed: a cancelled job is no longer active while it still cleans up and
     * writes its status, and a job started then would run alongside it and could have its status overwritten.
     */
    private fun isBusy() = job?.isCompleted == false

    @Synchronized
    private fun start(kind: Kind, block: suspend () -> Status): Boolean {
        if (isBusy()) return false
        _status.value = Status.Running(kind)
        val launched = scope.launch {
            val result = try {
                block()
            } catch (_: CancellationException) {
                Status.Cancelled(kind)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                Status.Failed(kind, e.message ?: e::class.simpleName)
            }
            _status.value = result
        }
        job = launched
        // A cancel that reaches the job before its coroutine starts skips the block (and its catch) entirely: report
        // it as cancelled here, unless a newer job has started since
        launched.invokeOnCompletion { cause ->
            if (cause !is CancellationException) return@invokeOnCompletion
            synchronized(this) {
                if (job === launched) _status.update { if (it is Status.Running && it.kind == kind) Status.Cancelled(kind) else it }
            }
        }
        return true
    }
}
