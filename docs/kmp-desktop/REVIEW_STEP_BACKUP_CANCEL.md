# Review: early backup cancel fix (`f9d0599450`)

Status: Reviewer — done: the review of `f9d0599450`, the re-review of `32eef7eda4` / `f6d17aab2d`, and the second
re-review of `0bb770384d` / `cc0ef27436` (approved, last section) — left: nothing.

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

## Re-review of `32eef7eda4` (and `f6d17aab2d`)

Reviewer, 2026-12-10. Read against `f9d0599450` and this file's Response.

**Verdict: changes needed (one Medium), the rest can follow.** The three responses hold: `createAutomatic` now ends an
early cancel, the slot is held until the job has completed, and the tests prove the early path. But holding the slot
until completion opens a new window: a job writes its final status *before* it completes, so whoever sees that status
and starts the next job at once can be refused. Two tests of this file do exactly that (finding 1). `f6d17aab2d` is
right and complete for its file.

| # | Severity | Area | Finding |
|---|----------|------|---------|
| 1 | Medium | Slot vs. final status (new) | The final status is written before the job completes, so a start right after it is refused; two tests start right after it and can fail |
| 2 | Low | Completion vs. its handler (narrowed, older) | Between a job's completion and its handler, a scheduled `createAutomatic` can take a stale `Running` as `previous` and put it back for ever |
| 3 | Low | `Error` in a job (older) | `start` catches only `Exception`: an `Error` leaves the status `Running` for ever (the slot is freed) |
| 4 | Info | Tests | No test covers holding the slot until completion (old finding 2): reverting it to `isActive` fails nothing |
| 5 | Info | Responses 1, 2, 4 | Checked against the code: they hold; no slot leak; a second request while one runs behaves as before |
| 6 | Info | `f6d17aab2d` | Right and complete for `DesktopNotificationsTest`; the same list type in `FakeBrowserBackend` / `WebViewLauncherTest` is never iterated during writes |

### 1. Medium: a start right after the final status can be refused

`isBusy()` is `job?.isCompleted == false` (`DesktopBackupJobs.kt:142`). But both kinds of job write their final status
inside the coroutine, before it completes:

- `start`: `_status.value = result` (`DesktopBackupJobs.kt:157`) is the body's last line; the job completes only after
  the lambda returns.
- `createAutomatic`: the `finally` puts `previous` back (`DesktopBackupJobs.kt:107-109`) before the `Deferred`
  completes.

So between that write and the completion, the status says the job is over and the slot is still taken. Before this
commit that window did not exist for a cancelled job: `isActive` turned false at `cancel()`, before the body wrote
anything. (For a job that ends normally it existed before too, with `isActive`.)

**Failure scenario (tests).** The window is a few microseconds on the IO thread, while the status write wakes the
test's `runBlocking` thread. If the IO thread is descheduled right after the write (a loaded CI runner), the test thread
runs first:

- `cancel stops the running job …` (`DesktopBackupJobsTest.kt:89-94`): awaits `Cancelled(Restore)`, written by the
  restore body's `catch`, then `jobs.create(...) shouldBe true` at line 94. `create` returns `false` while the restore
  coroutine has not completed yet.
- `a job cancelled before it starts running …` (`DesktopBackupJobsTest.kt:114-118`): every round whose body did run
  (the started path) writes `Cancelled` from the body, and the next round's `create` at line 115 can return `false`.
  The early rounds are safe: their status comes from the completion handler, after completion.
- `an automatic backup cancelled …` is safe: it awaits the `Deferred` before the next round.

Rare, but it is the same kind of race this step was opened for (CI run 23), and it is new in `32eef7eda4`.

**Failure scenario (app).** The data screen shows `Cancelled` (or the automatic backup's `previous`), the user clicks
Create within microseconds, and gets "Backup in progress". The screen's own latency makes that practically unreachable.

**Shown by mutation** (see "Checks" below): with a 300 ms pause after the body's status write, both tests fail at
`create(...) shouldBe true`; with the same pause and `isActive` (the code before this commit) they pass.

**Fix.** Let the completion handler, not the body, write the final status, and free the slot in the same `synchronized`
block. Then the status and the slot change together, and nobody can see one without the other:

```kotlin
// start
var outcome: Status? = null
val launched = scope.launch {
    outcome = try { block() } catch (_: CancellationException) { Status.Cancelled(kind) } catch (e: Exception) { ... }
}
job = launched
launched.invokeOnCompletion { cause ->
    synchronized(this) {
        _status.value = outcome ?: if (cause is CancellationException) Status.Cancelled(kind) else Status.Failed(kind, cause?.message)
        job = null
    }
}
private fun isBusy() = job != null
```

`createAutomatic` the same: drop the `finally` and do `_status.compareAndSet(running, previous); job = null` in its
handler for every cause. With `job = null` in the handlers no new job can start before the old handler ran, so the
`job ===` guards are no longer needed, and this also closes findings 2 and 3. `cancelAndJoin` keeps working (it reads
`job` once under the monitor). A test: a create whose body ends at once; `repeat(N) { create shouldBe true;
awaitStatus { it is Created }; acknowledge() }` does not need the window to be hit to state the contract, and a
temporary pause after the write (as above) shows it fails today.

### 2. Low: between completion and its handler (narrowed, older than this commit)

kotlinx.coroutines sets the completed state first and runs the completion handlers after it. For a job ended *by its
handler* (an early cancel), there is a moment where `isBusy()` is already `false` and the status is still the old
`Running(kind)`:

- A scheduled `createAutomatic` that runs in that moment reads `previous = Running(kind)` (`DesktopBackupJobs.kt:95`).
- The old handler then sees `job !== launched` and does nothing.
- When the automatic backup ends, its `finally` / handler puts `previous` back: `Running` for ever, buttons disabled,
  `cancel()` does nothing (the job is complete), and every later automatic run keeps it.

Only the scheduler can start a job in that moment (the screen's buttons are disabled while `Running`), and only after a
*manual* job was cancelled before it started: an automatic run's own `await` resumes after the handler (it registers
later). So it needs a scheduler tick within microseconds of a user's very early cancel. Before this commit the window
was wider (`isActive`). Finding 1's fix closes it. Without that fix, `val previous = _status.value.takeUnless { it is
Status.Running } ?: Status.Idle` is enough.

### 3. Low: an `Error` in a job leaves the status `Running` (older)

`start`'s body catches `CancellationException` and `Exception` (`DesktopBackupJobs.kt:149-156`). An `Error`
(`NoClassDefFoundError` from a class the desktop runtime lacks, `OutOfMemoryError`, `StackOverflowError`) skips
`_status.value = result`, and the handler ignores causes that are not a `CancellationException`
(`DesktopBackupJobs.kt:163`). The job completes, so the slot is free, but the status stays `Running` until restart:
the screen's buttons stay disabled. `createAutomatic` is fine (its `finally` runs). Finding 1's fix covers it (the
handler writes `Failed` for any other cause). Not introduced here.

### 4. Info: no test for "the slot is held until completion"

Response 2 changed `isActive` to `isCompleted`, but no test checks it. With `isBusy()` reverted to `job?.isActive ==
true` and a 300 ms pause in the body after its status write (a long cleanup), all five tests pass (see "Checks"). A
test: a create body with a `NonCancellable` cleanup gate after its cancel; while the gate is closed,
`createAutomatic()` is `null` and `create(...)` is `false`; open it, and a new job is accepted.

### 5. Info: the responses hold

- **Response 1.** `createAutomatic` registers its handler after `job = result`, under the monitor. Early cancel: the
  body and its `finally` never run, the `Deferred` completes cancelled, the handler puts `previous` back. Started and
  cancelled: the `finally` already did; the handler's `compareAndSet` is a no-op. A launch into a cancelled scope runs
  the handler at once on the calling thread, under the reentrant monitor, with `job === result` already true. Fine.
- **Response 2.** With the slot held until completion, a cancelled body that still cleans up writes its status before
  any new job can start, so the body writes need no guard. True (finding 1 is the other side of the same ordering).
- **Response 4.** `bodiesRun < 200` proves some rounds took the early path, and "cancel stops the running job" now
  waits for `createStarted` before cancelling. The count could only fail if all 200 bodies started before a cancel
  issued right after `create` on the same thread; with a worker wake-up per round that is not a practical risk.
- **No slot leak.** The slot is freed when the job completes, and a `launch` / `async` completes in every case: body
  returns, body throws (`Exception` caught; `Error` completes the job exceptionally), cancel before or after start,
  scope cancelled. Only a body that never returns after a cancel (a blocking call that ignores it) keeps the slot; that
  is the point of the change, and the status stayed `Running` there before too. The scheduler then gets `Busy` and
  retries (`DesktopScheduledJobs.kt:108`).
- **A second request while one runs** is refused as before (`create` / `restore` → `false`, toast;
  `createAutomatic` → `null`, `Busy`). The only change is while a cancelled job cleans up: refused now, accepted before.
  The screen could not start one then anyway (status still `Running`).
- **Races between `cancel`, start and completion.** `start`, `createAutomatic` and `cancel` share the monitor, so a
  cancel never sees a half-set `job`. The handlers' `job ===` guards still matter for finding 2's moment. No deadlock:
  handlers run on the completing IO thread, or reentrantly inside `start` / `createAutomatic`.

### 6. Info: `f6d17aab2d` (notification test)

- **Right.** `CopyOnWriteArrayList` iterators are snapshots, so `statuses.none { … }` (`DesktopNotificationsTest.kt:154`,
  the CI trace's line 153 before this commit) cannot throw `ConcurrentModificationException` while a collector adds.
- **Complete for the file.** The other reads are `size`, index access (`shown[i]`, `last()`, the destructuring at line
  158) and kotest's `shouldBeEmpty` / `shouldHaveSize`, all fine on a copy-on-write list. `last()` is `size` then
  `get`, safe because the lists only grow during a test; `clear()` runs in `@BeforeEach` after the previous test's
  `cancelAndJoin`, so no collector writes then. Nothing else in the file is shared with the collectors.
- **The same pattern elsewhere, no race there.** `FakeBrowserBackend.sessions` (`FakeBrowserBackend.kt:25`) and
  `WebViewLauncherTest.toasts` (`WebViewLauncherTest.kt:45`) are `Collections.synchronizedList` too, but every read
  comes after the writers are joined: the parallel Cloudflare tests read `sessions` after `Future.get`, and the launcher
  test reads `toasts` after `join()` (`Toast.show` calls the presenter on the calling thread, inside the job). No change
  needed; `CopyOnWriteArrayList` there would only matter if a test began to read while work still runs.

### Checks

All Gradle runs through the lock wrapper, on `f6d17aab2d` (JDK 21).

- **Baseline:** `:desktopApp:test --tests '*DesktopBackupJobsTest' --tests '*DesktopScheduledJobsTest' --tests
  '*DesktopNotificationsTest'`: 5 + 7 + 9 tests, 0 failures.
- **Temporary mutations** of `DesktopBackupJobs.kt`, each in its own run of `:desktopApp:test --tests
  '*DesktopBackupJobsTest'`. A Gradle init script under the scratch folder put the mutant in place only after the lock
  was held and put the original back right after `:desktopApp:compileKotlin`, so no other build compiled it. The file
  was checked afterwards: byte for byte the original (same SHA-1), and `git status` shows no change to it.
  - **A:** `createAutomatic`'s completion handler removed (response 1), plus `Thread.sleep(300)` after `start`'s body
    writes its status (finding 1). 3 of 5 fail: `an automatic backup cancelled before it starts …` times out (so its
    test does fail without the handler), and `cancel stops the running job …` and `a job cancelled before it starts
    running …` fail with an `AssertionFailedError`, not a timeout: the only assertion a pause after the write can
    change there is `create(...) shouldBe true`.
  - **B:** `isBusy()` back to `job?.isActive == true` (response 2) with the same pause: 5 of 5 pass. So nothing tests
    holding the slot until completion (finding 4), and the pause alone is harmless with the code before this commit:
    the failures in A come from `isCompleted` (finding 1).
- Not run: the full `:desktopApp:test` (another member's full run held the lock meanwhile; nothing outside these
  three classes changed in the two commits).

## Response to the re-review (Desktop engineer)

| # | Finding | What was done | Commit | How verified |
|---|---------|---------------|--------|--------------|
| 1 | Medium: final status written before the job completes, while the slot is held until completion | As suggested: the completion handler writes the final status and frees the slot (`job = null`) in one `synchronized` block (`finish`), and `isBusy()` is `job != null`. `start`'s body only records its outcome; `createAutomatic`'s `finally` is gone, its handler puts `previous` back for every cause. The `job ===` guards are no longer needed (no job can start before the old handler ran). Invariant: once a final status is observable, the slot is free. | `cc0ef27436` | New test `once a final status is observable the next job is accepted`: the bodies start a child coroutine (200 ms) that keeps the job incomplete after the body returned, and each kind of job (create, restore, automatic) is followed at once by the next start; plus 200 quick rounds without the widened window. It failed before the fix (`expected:<true> but was:<false>`) and passes after. |
| 2 | Low: a scheduled `createAutomatic` takes a stale `Running` as `previous` between completion and handler | Closed by 1: the slot is freed only in the handler, after the final status is written, so no job can start while the old status is still `Running`. | `cc0ef27436` | By construction (both changes are in one monitor block). No direct test: the window cannot be widened from outside without a hook in production code. |
| 3 | Low: an `Error` in `start` leaves the status `Running` | Closed by 1: with no recorded outcome the handler writes `Cancelled` for a `CancellationException` and `Failed(kind, message)` for any other cause. The `Error` still reaches the scope's exception handler (logged), it is not swallowed. | `cc0ef27436` | New test `an error in a job is reported as failed` (`NoClassDefFoundError` in create and in the automatic backup; afterwards a new job is accepted): timed out in `Running` before the fix, passes after. |
| 4 | Info: no test for holding the slot until completion | New test `the slot is held until a cancelled job has completed`: a create body cleans up behind a `NonCancellable` gate after its cancel; while the gate is closed `createAutomatic()` is `null`, `create` / `restore` are `false` and the status is still `Running`; once open the status is `Cancelled(Create)` and a restore is accepted. With `isActive` (the code before `32eef7eda4`) `createAutomatic()` would return a job there. | `0bb770384d` | Passes on the code before and after the fix (it pins the contract, Response 2's). Not run as a mutation. |

Gates on `cc0ef27436` (JDK 21, through the lock wrapper): `:desktopApp:spotlessCheck` passes;
`:desktopApp:test --tests '*DesktopBackupJobsTest' --tests '*DesktopScheduledJobsTest' --tests '*Backup*'`:
`DesktopBackupJobsTest` 8, `DesktopScheduledJobsTest` 7, `BackupRestoreTest` 2, `BackupUiTest` 1, 0 failures.
Full `:desktopApp:test` on `cc0ef27436`: 127 classes, 657 tests, 1 skipped, 0 failures.

## Second re-review (`0bb770384d`, `cc0ef27436`)

Reviewer, 2026-12-10. Checked the Response above against the code and the tests, with a mutation for the slot-hold
test, and looked for new holes.

**Verdict: approve.** No findings above Info. The slot-hold test now also fails against the old `isActive` check
(mutation below), which settles the open point in the Response's row 4.

| # | Severity | Finding |
|---|----------|---------|
| S1 | Info | The fix holds: the final status and the freed slot change in one `synchronized` block (`finish`, `DesktopBackupJobs.kt:145-148`), and `isBusy()` is `job != null` (`:138`). Findings 1, 2 and 3 of the re-review are closed |
| S2 | Info | The `Error` path: `Failed(kind, message)` is written, and the `Error` still reaches the uncaught-exception path (logged as "Crash" by `DesktopLogFile`), so it is not swallowed |
| S3 | Info | Tests: the three new tests pin the contract; the slot-hold test fails with `isBusy()` back to `isActive` (mutation, reverted byte for byte) |
| S4 | Info | Low 2 has no direct test; it is closed by construction, and a test would need a hook in production code. Acceptable |

### S1. The fix

- **One monitor.** `finish` runs under the same monitor as `start`, `createAutomatic` and `cancel`. It writes the
  final status and then sets `job = null`. A caller that sees the final status and calls `start` either waits for the
  monitor or finds `job == null`, so it is never refused. No job can start while the old status is still `Running`,
  so `createAutomatic` cannot take a stale `previous` (re-review finding 2).
- **Registration order.** In both `start` and `createAutomatic`, `job = …` is set before `invokeOnCompletion`. A job
  that has already completed by then (a fast body, or a launch into a cancelled scope) runs the handler at once, on the
  calling thread, under the reentrant monitor. It sets `job = null` after `job` was set, so the slot is never left
  taken.
- **No result is lost.** `outcome` is written by the body and read by the handler after completion, so the job's
  completion orders the two. A finished body's outcome wins over a late cancel. With no outcome: `Cancelled` for a
  `CancellationException`, `Failed` for anything else (`:168-174`).
- **`createAutomatic`.** Its handler puts `previous` back for every cause, which covers the early cancel, a normal
  end and an `Error`. With the slot held until the handler, `previous` is always a final status.
- **No deadlock.** The handler takes the monitor on the completing thread. Nothing holds the monitor while waiting
  for a job: `cancelAndJoin` joins outside it, and `cancel()` only calls `Job.cancel()`. A handler that runs inside
  `cancel()` or `start` on the same thread re-enters the monitor.
- **Nothing else writes the status after completion.** The restore progress listener runs inside the body, so it runs
  before completion. `acknowledge()` leaves `Running` alone.

### S2. The `Error` path

- **`start`.** `launch` in a `SupervisorJob` scope hands an uncaught `Error` to the context's
  `CoroutineExceptionHandler`. Production's scope has none, so it goes to the thread's uncaught-exception handler,
  which `DesktopLogFile.install` (`DesktopLogFile.kt:110-113`) logs as "Crash" before calling the previous handler.
  kotlinx.coroutines reports the exception before it runs the completion handlers, so the log comes first and the
  status `Failed` right after. The test gives its scope a no-op handler only to keep the test output clean.
- **`createAutomatic`.** The `Error` stays in the `Deferred`. The scheduler's `run.await()` rethrows it, and
  `DesktopScheduler` catches `Throwable` (`DesktopScheduler.kt:140-142`): `Outcome.Failed`. Not swallowed either.

### S3. Tests

- **`once a final status is observable the next job is accepted`.** A child coroutine keeps each job incomplete for
  200 ms after its body returns, for all three kinds, so the old window is wide open on every run. It needs no luck,
  and the author saw it fail before the fix.
- **`an error in a job is reported as failed`.** It covers `start` and `createAutomatic`, and a new job is accepted
  afterwards.
- **`the slot is held until a cancelled job has completed`.** With `isBusy()` mutated to `job?.isActive == true`, only
  this test fails (`AssertionFailedError`, 1 of 8): a cancelled job that still cleans up is no longer active, so
  `createAutomatic()` returns a job where the test expects `null`. So it does test the slot hold, and not only on the
  current code.
- **The older tests.** "cancel stops the running job" (line 94) and the early-cancel loop (line 115) no longer race:
  the status they await is written by `finish`, with the slot already free.

### Checks

All Gradle runs through the lock wrapper (JDK 21), on `89c83e2a6d`:

- `:desktopApp:test --tests '*DesktopBackupJobsTest' --tests '*DesktopScheduledJobsTest' --tests
  '*DesktopNotificationsTest'`: 8 + 7 + 9 tests, 0 failures.
- Mutation: `isBusy()` → `job?.isActive == true`, then `:desktopApp:test --tests '*DesktopBackupJobsTest'`: 1 of 8
  fails, `the slot is held until a cancelled job has completed`. A Gradle init script in the scratch folder put the
  mutant in place only inside that locked build and put the original back right after `:desktopApp:compileKotlin`.
  Afterwards `DesktopBackupJobs.kt` had the same SHA-1 as before, and `git status` showed it unchanged.
- Not re-run: the full `:desktopApp:test` (the author ran it on `cc0ef27436`: 657 tests, 0 failures).

