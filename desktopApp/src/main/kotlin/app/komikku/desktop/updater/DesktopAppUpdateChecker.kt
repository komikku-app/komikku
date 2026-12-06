package app.komikku.desktop.updater

import app.komikku.desktop.scheduler.DesktopScheduler
import app.komikku.desktop.scheduler.DesktopSchedulerPreferences
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.release.interactor.GetApplicationRelease
import tachiyomi.domain.release.model.Release
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * KMK: the desktop counterpart of Android's `AppUpdateChecker` (P6), on the same interactor and rules:
 * [GetApplicationRelease] reads the GitHub releases of [DesktopUpdaterConfig.repository] (the desktop `ReleaseService`
 * keeps only releases with an installer for this OS and a tag that can be compared), skips pre-releases and compares the
 * tags with the desktop app's own version (stable: version name, preview: commit count). Like Android, it offers the
 * next release only (one version at a time); like Android since mihonapp/mihon#3658, every start checks and nothing
 * throttles the checks.
 *
 * The last check that got an answer (update or not) is the scheduled task's last run
 * ([DesktopSchedulerPreferences.lastAppUpdateCheck]); a failure is not recorded. An automatic check within
 * [FAILURE_RETRY_DELAY] of the last check of this process returns that check's result (answer or failure) without
 * contacting GitHub, so the start-up check and the scheduler's catch-up right after it never both ask, whichever of the
 * two gets the answer first; after a failure the scheduled task retries after its short delay. Checks never run at the
 * same time.
 *
 * A found update is published in [available]; the window shows it (release notes, "Open on GitHub" opens the release
 * page in the browser). There is no in-app download / install on desktop: installers are per OS and per package format
 * and need the OS installer anyway (and are unsigned so far), so the release page is the update path.
 */
class DesktopAppUpdateChecker(
    private val getApplicationRelease: GetApplicationRelease,
    val config: DesktopUpdaterConfig,
    private val schedulerPreferences: DesktopSchedulerPreferences,
    private val now: () -> Long = System::currentTimeMillis,
    /** The asset names of the releases found, filled by the `ReleaseService`'s download link selection. */
    val releaseAssets: DesktopReleaseAssets = DesktopReleaseAssets(),
) {

    sealed interface Check {
        data class NewUpdate(val release: Release) : Check
        data object NoNewUpdate : Check

        /** The build flag is off or the version cannot be compared: nothing was contacted. */
        data object Disabled : Check
        data class Failed(val error: Throwable) : Check
    }

    private val mutex = Mutex()

    /** The last check of this process that contacted GitHub (time, result), for [FAILURE_RETRY_DELAY]; guarded by [mutex]. */
    private var lastResult: Pair<Long, Check>? = null

    private val _available = MutableStateFlow<Release?>(null)

    /** The newest release found by the last check that found one, until the user dismisses it ([dismiss]). */
    val available: StateFlow<Release?> = _available.asStateFlow()

    val isEnabled: Boolean get() = config.isActive

    suspend fun check(forceCheck: Boolean = false): Check {
        if (!isEnabled) return Check.Disabled
        return mutex.withLock {
            if (!forceCheck) {
                val at = now()
                lastResult?.let { (checkedAt, result) ->
                    if (checkedAt in (at - FAILURE_RETRY_DELAY.inWholeMilliseconds + 1)..at) return@withLock result
                }
            }
            contactGitHub(forceCheck).also { result ->
                lastResult = now() to result
                if (result !is Check.Failed) schedulerPreferences.lastAppUpdateCheck().set(now())
            }
        }
    }

    private suspend fun contactGitHub(forceCheck: Boolean): Check {
        return try {
            val result = withIOContext {
                getApplicationRelease.await(
                    GetApplicationRelease.Arguments(
                        isFoss = false,
                        isPreview = config.isPreview,
                        commitCount = config.commitCount,
                        versionName = config.versionName,
                        repository = config.repository,
                        forceCheck = forceCheck,
                    ),
                )
            }
            when (result) {
                is GetApplicationRelease.Result.NewUpdate -> {
                    _available.value = result.release
                    Check.NewUpdate(result.release)
                }
                // `OsTooOld` is Android-only (never returned by the interactor today)
                else -> Check.NoNewUpdate
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Unable to check for an app update", e)
            Check.Failed(e)
        }
    }

    fun dismiss() {
        _available.value = null
    }

    /**
     * Android's start-up check (`MainActivity.CheckForUpdates`, on every cold start). Called before the scheduler starts;
     * when the scheduler's catch-up finds the update check due too, it waits for this one (checks never run at the same
     * time) and returns its result without asking GitHub again ([FAILURE_RETRY_DELAY]).
     */
    fun checkOnStart(scope: CoroutineScope): Job? {
        if (!isEnabled) return null
        return scope.launch { check() }
    }

    companion object {
        /**
         * How long an automatic check reuses the last result of this process (answer or failure); also the scheduler's
         * `Busy` retry delay.
         */
        val FAILURE_RETRY_DELAY = 10.minutes
    }
}

const val APP_UPDATE_CHECK_TASK = "app update check"

/**
 * Android's `AppUpdateJob` (every 3 days, a non-forced check): off when the updater is disabled. The last run is the
 * last check that got an answer ([DesktopSchedulerPreferences.lastAppUpdateCheck], written by the checker). A failed
 * check (e.g. offline) is not recorded and retried after the scheduler's short delay ([DesktopScheduler.Outcome.Busy],
 * 10 minutes) instead of waiting a whole interval.
 */
fun appUpdateCheckTask(
    checker: DesktopAppUpdateChecker,
    schedulerPreferences: DesktopSchedulerPreferences,
) = DesktopScheduler.Task(
    name = APP_UPDATE_CHECK_TASK,
    intervalMillis = { if (checker.isEnabled) 3.days.inWholeMilliseconds else 0L },
    lastRun = { schedulerPreferences.lastAppUpdateCheck().get() },
    retryDelay = DesktopAppUpdateChecker.FAILURE_RETRY_DELAY,
    run = {
        when (checker.check()) {
            is DesktopAppUpdateChecker.Check.Failed -> DesktopScheduler.Outcome.Busy
            else -> DesktopScheduler.Outcome.Done
        }
    },
)
