# Review: early backup cancel fix (`f9d0599450`)

Status: Reviewer — done: the fix in `DesktopBackupJobs.start`, its races, `createAutomatic`, `cancelAndJoin`, and the
new test — left: nothing (see "Not covered").

**Verdict: approve, with one Low to follow up.** The cause is right, and the fix is correct for `create` / `restore`.
`createAutomatic` has the same hole and was not touched (finding 1). Two older races around the one-job slot remain
(finding 2). They are not introduced here.

## Cause

`scope.launch` uses `CoroutineStart.DEFAULT`, so the body is dispatched to `Dispatchers.IO`. If `cancel()` reaches the
job before an IO thread runs it, the dispatched task resumes the coroutine's first continuation with the
`CancellationException`. The suspend lambda throws at its first line, before the `try`. So neither the `catch` that
reports `Cancelled` nor `_status.value = result` runs, and the status stays `Running` for ever.

This matches CI run 23's timeout. The second half of `cancel stops the running job …` does `create`, then
`awaitStatus { Running }`. That returns at once, because `start` sets `Running` synchronously. It then cancels at
once, often before the body runs.

## Findings

| # | Severity | Area | Finding |
|---|----------|------|---------|
| 1 | Low | `createAutomatic` | The same early cancel leaves the status `Running` for ever: the `async` body and its `finally` never run |
| 2 | Low | One-job slot (from before the fix) | `isActive` frees the slot while a cancelled job still runs its cleanup; the old body's unguarded write (and `createAutomatic`'s by-value `compareAndSet`) can overwrite the next job's `Running` |
| 3 | Info | The fix | Guard, ordering, monitor and "never overwrite a result" all hold; `cancelAndJoin` fine |
| 4 | Info | Tests | The new test hits the window in most of its 200 rounds but does not prove it; the older test's second half now mostly tests the early path |

### 1. Low: `createAutomatic` has the same hole

`createAutomatic` (`DesktopBackupJobs.kt:93-113`) starts `scope.async` with `DEFAULT` start. Its `try` / `finally`
(`_status.compareAndSet(running, previous)`) is inside the body, so a cancel before the body runs skips it too:

- The data screen's cancel during an automatic backup can do this; at app exit it does not matter.
- The status stays `Running(Create)` for ever. The screen's buttons stay disabled, and `cancel()` on the finished job
  does nothing.
- The next scheduled run takes `previous` = that stuck `Running` and puts it back at its end.
- The scheduler itself is fine: `run.await()` throws, and the task counts it as a failure.

The window is microseconds after the scheduler starts the backup, so a user rarely hits it. It is the same bug,
though.

Fix:

```kotlin
result.invokeOnCompletion { synchronized(this) { if (job === result) _status.compareAndSet(running, previous) } }
```

This is safe next to the `finally`, because `compareAndSet` is idempotent. Add a test like the new one for
`createAutomatic`.

An alternative is `start = CoroutineStart.ATOMIC` for both `launch` and `async`. The body then always starts and
meets the cancel at its first suspension, so the existing `catch` and `finally` run. Check its opt-in status in
coroutines 1.11.0 first.

### 2. Low: the slot opens before a cancelled job ends (older than this fix)

`start` and `createAutomatic` refuse a new job only while `job?.isActive == true`. A cancelled job is "cancelling"
(`isActive == false`) while its body still runs: the creators' temporary-file cleanup, or a restore stopping between
entries. A new job can start in that time:

- the scheduler's `createAutomatic`, or `start` from code;
- the user cannot, because the screen's buttons stay disabled while the status is `Running`.

Two effects:

- **Overwritten status.** The old body then runs `_status.value = result` (`DesktopBackupJobs.kt:146`) with no
  `job === launched` guard and overwrites the new job's `Running` with `Cancelled`. The new handler has that guard; the
  body's own write does not.
- **Value equality.** `createAutomatic`'s `finally` compares by value. `Running(Create)` equals another job's
  `Running(Create)`, so an old automatic run can put `previous` over a new create's `Running`.
- **Overlap.** Two backups run at once for that moment.

Fix: hold the slot until the job completes (`job?.isCompleted == false`). Guard the body's write the same way, under
the monitor. If it waits, add it to ISSUES.md next to the backup entries.

### 3. Info: the fix holds

- **Same monitor.** The handler's `synchronized(this)` locks the `DesktopBackupJobs` instance: the lambda has no
  receiver. That is the same monitor as the `@Synchronized` `start`, `cancel` and `createAutomatic`, and the block in
  `cancelAndJoin`.
- **A new job started right after the cancel.** Either the handler runs first (it sets `Cancelled`, then the new
  `start` sets `Running`), or the new job wins the monitor first (then `job !== launched` and the handler does
  nothing). `createAutomatic` also replaces `job`, so the guard covers it.
- **Ordering in `start`.** `job = launched` is set before `invokeOnCompletion`. A job that is already complete (for
  example, a launch into a cancelled scope) runs the handler at once on the same thread, under the reentrant monitor,
  with `job === launched` already true. That is fine.
- **No deadlock.** The handler normally runs on the IO thread that completes the job, outside any lock. `cancel()`
  holds the monitor only while calling `Job.cancel()`, which does not complete a started `launch` in the same call.
- **A result is never overwritten.** The handler acts only on a `CancellationException` cause, and only while the
  status is still `Running` of its kind:
  - a body that finished (`Created` / `Restored` / `Failed`, or `Cancelled` from the `catch`) is left alone, even if the
    cancel arrives after the body's last write;
  - a `Failed` has a `null` cause, because the `catch` handles the exception.
- **`cancelAndJoin` at exit.** A job cancelled before its start completes as soon as an IO thread runs the dispatched
  task. The handler was registered before `join`'s node, so it runs before `join` resumes. No change needed.

### 4. Info: what the tests show

- **The new test.** `create` and then `cancel()` on the same thread race the IO dispatcher waking a worker. Most of
  the 200 rounds cancel before the body runs, and the old code times out on the first such round (5 s). The rest take
  the started path, which also ends `Cancelled`. So the test catches a regression with near certainty, but nothing
  shows how many rounds hit the window. Counting `createBackup` calls and asserting fewer than 200 would make that
  explicit.
- **The older test.** `cancel stops the running job …` meant to cancel a *running* create. It now mostly cancels
  before the body starts. Let `createBackup` complete a `CompletableDeferred` before `awaitCancellation()`, and await
  it before `cancel()`, so that half again tests the started path.
- **Gradle.** One targeted run through the lock wrapper: `:desktopApp:test --tests
  'app.komikku.desktop.backup.DesktopBackupJobsTest'` on `f9d0599450`: 4 tests, 0 failures (the new one 0.29 s for its 200 rounds).

## Not covered

- I did not run the new test against the code before the fix: no mutation in the main checkout. The commit message
  says it failed there, and the analysis under "Cause" agrees.
- The Android counterparts (`BackupCreateJob` / `BackupRestoreJob`, WorkManager) are not affected.

## Response (Forge)

| # | Status | Commit | Response |
|---|--------|--------|----------|
| 1 | Fixed | `32eef7eda4` | `createAutomatic` registers the same completion handler: an early cancel puts the previous status back when the job is still the current one. New test `an automatic backup cancelled before it starts puts the previous status back` (200 rounds) fails without the handler (checked by removing it) and passes with it. The scheduler already treats a cancelled `await` as a failure. |
| 2 | Fixed | `32eef7eda4` | The one-job slot is held until the job has completed (`isBusy()` = `job?.isCompleted == false`), so a job cancelled while cleaning up still holds it and its body's status write always comes before a new job's. With that, the body writes need no guard; the completion handlers keep their `job ===` guard because they run after completion. |
| 4 | Fixed | `32eef7eda4` | The early-cancel test counts the bodies that ran and asserts fewer than 200, so it proves the early path was taken; "cancel stops the running job" waits for the create body to start before cancelling, so it tests a running create again. |

Tests: `DesktopBackupJobsTest` 5, `DesktopScheduledJobsTest` 7, `DesktopSchedulerTest` 9, `ScheduleSettingsUiTest` 1, 0 failures; `:desktopApp:spotlessCheck` passes.
