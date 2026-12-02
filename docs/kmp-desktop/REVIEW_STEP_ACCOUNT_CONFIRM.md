# Review: tracker account confirmation and held sync, Companion log tag, browser guard, runtime JDK

**Status:** reviewed 2026-12-02 by the Reviewer. No High findings. One Medium finding in item 1 should be fixed before
ANSWER 020 is reported as done. The Low and Info findings can be fixed or recorded in `ISSUES.md`. Verdicts are at the
end.

Commits reviewed: `5858cff507`, `fed55228da`, `74f7d0c779` (item 1); `5a055cba6e` (item 2); `af1fdd7f3c` (item 3);
`680d65bd0f` (item 4); `d19449d827` (docs).

Tests run (JDK 21, lock wrapper, on the tree at `18915c29d5`):
`:desktopApp:test --tests '*TrackingTest*' --tests '*LogTagTest*' --tests '*DesktopBrowserGuardTest*' --tests '*TrackingUiTest*'`.
All four classes pass: `TrackingTest` 27/27, `TrackingUiTest` 1/1, `LogTagTest` 1/1, `DesktopBrowserGuardTest` 1/1.
The network files that were uncommitted when this review started are now committed (`f98c2dea3e`) and compiled.
Not run: `spotlessCheck`, the full `:desktopApp:test` and packaging (`createRuntimeImage`). Item 4 was reviewed by
reading it and the Compose plugin 1.12.2 bytecode.

## What was checked and holds

- **Every sync path goes through the desktop `TrackerManager`.** I listed every reference to `TrackerManager` in
  `desktopApp/src/main`, `app-shared/src` and the generated borrowed copy (`app-shared/build/generated/borrowed/desktopCopy`).
  None of them reaches a held tracker:
  - `TrackChapter` uses `get`. It serves the reader hook (`DesktopReaderTrackerHook`) and the delayed job, which only
    replays through `TrackChapter`. A held tracker returns `null`, so nothing is pushed or queued, and items already
    queued stay queued rather than being removed.
  - `RefreshTracks` uses `get`.
  - `AddTracks` and `bindEnhancedTrackers` use `loggedInTrackers`.
  - `TrackingScreenModel`, `LibrarySettingsScreenModel` and `LibraryFilterSort` use the flow, `getAll` and `get`.
  - `BackupFileValidator` only reports a held tracker as not logged in.
  - `MigrateMangaUseCase` reads `trackers`, but only enhanced trackers, which are never held. Restore only writes
    database rows.
  - `MangaDex` and `FollowsHandler` use `mdList` directly. MDList has PKCE and is never held.
  - `trackers` is read directly only by the settings screen and the settings search, which don't sync.
  - `DesktopLibraryUpdater` has no tracker refresh.

  So one seam is enough, as the commit says.
- **Restart with a held tracker.** The trackers exist only inside `TrackerManager`, so nothing can sync before its `init`
  logs the held ids out. Credentials and the hold live in the same `DesktopPreferenceStore` file, which writes
  synchronously. The hold is written before the login starts, so a crash after the credentials are stored always leaves
  the hold on disk. Closing the window exits the app (`onCloseRequest = ::exitApplication`), so the next start handles a
  quit during the confirmation.
- **Settings row (point 5).** The Android row (`TrackingPreferenceWidget` on `master`) shows only the tracker name and a
  check icon. The new work left the desktop row as it was (see F6 for what it already shows).
- **Treating a pasted address that carries this login's `state` as bound is sound.** The `state` is 256 random bits, made
  per login, and compared in constant time. It appears only in the authorize URL that the user's own browser opens, so
  someone handing over a code or token issued to their own account cannot know it. A pasted address with another login's
  `state` is still refused. MyAnimeList's PKCE uses the `plain` method, but it binds just as well for the same reason:
  the code would have to be issued for this login's challenge.
- **`DesktopTrackerAccount` lookups.**
  - They run inside `withIOContext`, use the shared client (connect 30 s, read 30 s, call 120 s), and Cancel stops them.
  - The token goes only to the service's own host, in a `Bearer` header. `DesktopHttpLog` (`f98c2dea3e`) redacts
    `Authorization`, and the warning log line includes only the tracker name and the exception (`HttpException` says
    only "HTTP error <code>").
  - Garbage JSON, a non-2xx response or a missing key throws, and the caller turns that into "could not read the
    account name". The one exception is JSON `null`: see F5.
- **Dialog behaviour.** `onDismissRequest = {}`, so only the two buttons close it. A failed lookup still asks
  (`name = null`). Cancel, leaving the screen and the CancellationException path all log out an unconfirmed login.
- **Tests are real.** Order 26 drives the real `TrackChapter` through the reader hook and checks both the remote and the
  delayed store. Order 27 checks the restart path. Order 25 runs the real request code against a local server and checks
  the headers. Gaps are listed in F7.
- **No AI attribution** in the commits or files. The base `strings.xml` in `i18n-kmk` is the only file `master` owns
  among the item 1 changes. Strings are only in `i18n-kmk` base.

## Findings

### F1 (Medium): Bangumi and MangaUpdates show a numeric id as the account name, and Bangumi is one of the trackers that asks for confirmation

- **Where:** `desktopApp/src/main/kotlin/app/komikku/desktop/track/DesktopTrackerAccount.kt:46` (`else -> tracker.getUsername()`).
- **Problem:** `DesktopTrackerAccount` asks the service only for AniList and Shikimori, on the grounds that the other
  trackers store a name the user knows. Two of them don't:
  - Bangumi stores `api.getUsername()`. As `Bangumi.login` itself notes, that is the stringified user id when the user
    never set a username.
  - MangaUpdates stores `authenticated.uid.toString()` (`MangaUpdates.login`), so its name is always a number.
- **Failure scenario:** A Bangumi user without a username pastes a code someone sent them. The confirmation dialog says
  "Logged in to Bangumi as 873214". The user can't tell their own id from the sender's, so the confirmation that
  ANSWER 020 asks for confirms nothing. MangaUpdates only shows a message, but "Logged in to MangaUpdates as 1234567"
  right after typing a username is wrong too.
- **Proposed fix:** Add Bangumi to the lookup: `GET /v0/me` with the stored token, show `nickname`, and add `username`
  when it is set. For MangaUpdates, ask `GET /v1/account/profile` for `username`, or have the credentials path show the
  username the user just typed. Add both to order 25.

### F2 (Low): "This is my account" can release the hold while "Not you? Log out" is still logging out

- **Where:** `TrackingSettingsScreen.kt:344` (`confirmAccount`) and `:354` (`rejectAccount` calls `logout`, which
  releases the hold in its `finally`).
- **Problem:** `confirmAccount` checks only that the dialog is still `ConfirmAccount`. It doesn't check `busy` or
  `awaitingConfirmation`. `rejectAccount` sets `busy` and runs the logout on the IO dispatcher. The buttons are disabled
  only from the next frame.
- **Failure scenario:**
  1. The user double-clicks across the two buttons, or two click events land in one frame: "Not you" first, then
     "This is my account".
  2. `confirmAccount` releases the hold while `DesktopTrackerLogin.logout` has not run yet.
  3. Until it runs, the unconfirmed account is logged in and visible to `TrackChapter`. A chapter finished in the reader
     at that moment is pushed to it.

  The window is short, but it is exactly the case the hold exists for.
- **Proposed fix:** In `confirmAccount`, inside the lock, return when `state.value.busy` or when
  `awaitingConfirmation !== dialog.tracker`. In `rejectAccount`, call `tracker.logout()` synchronously first. It is a
  local preference write for every tracker that can be held, since none of them is MDList. Only then release the hold
  and dismiss.

### F3 (Low): A cancelled risky login releases its hold before its job ends, and its late logout can hit a newer login

- **Where:** `TrackingSettingsScreen.kt:306` (the logout in the `CancellationException` catch), with `dismiss()` at
  `:389`, which calls `dropUnconfirmed` and releases at once.
- **Problem:** Cancel logs out and releases the hold immediately. The cancelled job can still store credentials until
  its `withIOContext` returns, because a tracker's `login` may be in a non-cancellable stretch. The catch's
  `tracker.logout()` then runs unconditionally. Two consequences:
  - **(a) Sync window.** Between the late `saveCredentials` and that logout, the tracker is logged in and not held.
  - **(b) A newer login is logged out.** Example sequence:
    1. Cancel a pasted AniList login.
    2. Start a new login with this login's `state`, which needs no confirmation.
    3. The old job finishes afterwards. Its catch logs AniList out again. Or its late store overwrites the new token
       first and is then logged out.
    4. The user saw "Logged in to AniList as …" and ends up logged out.

  This path has no test.
- **Proposed fix:** Tie the hold to the job instead of the dialog. In `dismiss`/`onDispose`, log out but keep the hold
  when a risky job is still running. Release it from the job's completion (`loginJob.invokeOnCompletion`, after the
  catch's logout). Give each login a generation number and have the catch log out only when no newer login of that
  tracker has started. Add a test that cancels a slow risky login whose `login` stores credentials after a delay.

### F4 (Info): A login that needs no confirmation doesn't clear an earlier hold of the same tracker

- **Where:** `TrackingSettingsScreen.kt:298` (`holdUntilConfirmed` is called only for risky logins; nothing releases on
  a bound success).
- **Problem:** The normal flows never leave a hold behind, because the dialog is modal and every exit releases it. But a
  hold that escaped those exits makes the tracker look logged out in settings, since the row reads
  `loggedInTrackersFlow`. Ways it could escape: an `Error` thrown in the login coroutine, or a future screen that holds
  without the dialog. The user then logs in again with a bound login, which doesn't release. Sync stays silently off,
  and the next start logs out the login the user just made.
- **Proposed fix:** On a successful login with `needsConfirmation == false`, call `trackerManager.release(tracker.id)`.
  This costs one line.

### F5 (Low): The account-name parsing accepts JSON `null`, and the dialog shows only a display name

- **Where:** `DesktopTrackerAccount.kt:54` and `:63` (`jsonPrimitive.content`).
- **Problem:** `JsonNull.content` is the text `"null"`, and a number becomes its digits. So `{"nickname": null}` produces
  "Logged in to Shikimori as null", which counts as a name and not as a failed lookup. ANSWER 020 says a failed lookup
  must be reported as one.
- **Second point:** Shikimori nicknames allow any Unicode. Someone can register a nickname that looks like the victim's
  (Cyrillic and Latin look-alikes are common on that site), and the dialog shows nothing else.
- **Proposed fix:**
  - Read the field with `jsonPrimitive.takeIf { it.isString }?.contentOrNull` and throw when it is missing.
  - In the confirmation dialog, show the stored account id next to the name for AniList, Shikimori and Bangumi
    ("as Name (id 42)"), for example as a second line, so look-alike names can be told apart.
  - Add a malformed 200 response and a `null` name to order 25.

### F6 (Low): The desktop settings row shows the stored user name, which Android's row does not

- **Where:** `TrackingSettingsScreen.kt:478` (`loggedIn -> tracker.getUsername()…`).
- **Problem:** ANSWER 020 says to follow Android here. Android's row has no account subtitle. The desktop subtitle
  predates this work (`677dd0bbf8`) and shows an id for AniList, Shikimori and MangaUpdates. PROGRESS.md records it as an
  open question, which is right.
- **Proposed fix:** Drop the subtitle to match Android, unless the Architect decides to keep it. If it stays, it should
  show the looked-up name rather than an id.

### F7 (Info): Test gaps

Paths that matter for "nothing is synced before the confirmation" but have no test:

- Cancel after the cancelled login stores its credentials (F3).
- `RefreshTracks` / `AddTracks` / `DelayedTrackingUpdateJob.runOnce` while held. Only `TrackChapter` is exercised. The
  others are safe by reading, through the same `get`.
- A malformed lookup response (F5).
- The DI wiring of `desktop_trackers_held`. Order 27 builds its own store.

Order 26's negative check waits a fixed `delay(500)`. That is fine locally, but it is a time-based negative.

### F8 (Low): Files describe the maintainer's machine

- **Where:**
  - `docs/kmp-desktop/BUILDING.md:230`: "Checked on the maintainer's Mac … (`temurin-27.jdk`)".
  - `desktopApp/src/test/kotlin/app/komikku/desktop/DesktopDataDirTeardown.kt:25`: "appeared in the maintainer's Safari".
- **Problem:** COORDINATION.md forbids writing anything about the maintainer's machine into a file. The repository is
  public. The commit messages of `680d65bd0f` and `af1fdd7f3c` say the same, but pushed commits are not rewritten.
- **Proposed fix:** Rephrase the files neutrally, for example "checked on a Mac with JDK 21 and JDK 27 installed" and
  "login tabs opened in the default browser while the tests ran".

### F9 (Low): The app's `LocalUriHandler` no longer falls back to `xdg-open` on Linux

- **Where:** `desktopApp/src/main/kotlin/app/komikku/desktop/Main.kt:274` (the new `UriHandler`) and
  `desktopApp/src/main/kotlin/app/komikku/desktop/platform/DesktopBrowser.kt:22` (`systemBrowser`).
- **Problem:** Compose's own `DesktopUriHandler` (ui-desktop 1.12.2, checked in the bytecode) does three things:
  - it calls `Desktop.browse` when `BROWSE` is supported;
  - on Linux it otherwise runs `xdg-open <uri>`;
  - elsewhere it throws.

  `DesktopBrowser.open` returns `false` silently when `BROWSE` is unsupported, which is common on KDE and on Wayland
  sessions without the GNOME libraries. So the commit is not quite behaviour-neutral for users: on such a Linux
  desktop, the migration guide button in `MigrateSourcePane`, the one `LocalUriHandler` caller in the desktop build,
  used to open the page and now does nothing. On macOS and Windows, the only change is that an exception from
  `browse` is now logged instead of thrown, which is an improvement. Every other desktop link, including the tracker
  login page, already had this limitation before.
- **Proposed fix:** Add the fallback to `DesktopBrowser`'s default `systemBrowser`: on Linux, when `BROWSE` is
  unsupported, run `ProcessBuilder("xdg-open", uri.toString())`. All links, including OAuth logins, then work on those
  desktops. Linux testing is priority 3, so this belongs in `TESTING_LINUX.md` too.

### F10 (Low): The browser guard prevents the browser call, but it doesn't always fail the test, and two paths bypass it

- **Where:** `desktopApp/src/test/kotlin/app/komikku/desktop/DesktopDataDirTeardown.kt:30`.
- **Problem:**
  - The guard throws an `AssertionError` on whatever thread opens the page. When that thread is a screen-model
    coroutine on the Swing or IO dispatcher, or the AWT event thread, the error goes to the uncaught handler and the
    test passes. The browser is still not reached, which is the main goal, but the claim that such a test fails holds
    only for calls on the test thread.
  - The guard is installed in `beforeAll`. Kotlin companion `init` blocks run at class load, and a `PER_CLASS` test
    instance is constructed before `BeforeAllCallback`. Both run unguarded.
  - A test that renders a screen outside `KomikkuApp` gets Compose's default `UriHandler`, which calls `Desktop.browse`
    directly.

  Nothing does any of this today, and I found no other opener: `ProcessBuilder` is used only by the notifiers, and the
  child JVMs (`UiSmokeStartTest`, `DesktopSingleInstanceTest`) pass `-Djava.awt.headless=true`. Thread safety is fine:
  `@Volatile` fields read once per call, and `forkEvery = 1` gives each class its own JVM.
- **Proposed fix:**
  - Have the guard record each attempt as well as throw, and fail in `afterAll` when the list is not empty.
  - Optionally, give UI tests that render screens directly a guard `LocalUriHandler`.

### F11 (Low): `logTag` reads `enclosingClass` on every log call

- **Where:** `core/common/src/main/kotlin/exh/log/Logging.kt:16`.
- **Problem:** `type.enclosingClass?.takeIf { type.simpleName == "Companion" }` calls the reflective, uncached
  `getEnclosingClass()` for every `xLog*` line, including lines from classes that are not companions, and only then
  checks the name.
- **Proposed fix:**
  `if (type.simpleName == "Companion") type.enclosingClass?.simpleName ?: type.simpleName else type.simpleName`.
  Make the same change in `docs/kmp-desktop/android-fixes/log-tag-companion.patch`, which carries the same blob
  (`fa4631b6ce..42762821e2`), so the later merge of `master` stays clean.
- **Robustness:** With R8, which can strip `InnerClasses`, `enclosingClass` is `null` and the tag falls back to
  `simpleName` as before. Nothing breaks.

### F12 (Low): The runtime JDK override depends on the Compose plugin's ordering, and ProGuard is not covered

- **Where:** `desktopApp/build.gradle.kts:342` (`afterEvaluate { …configureEach { javaHome.set(runtimeJdkHome) } }`).
- **Problem:** The Compose plugin sets `javaHome` with `Property.set(…)` in its own `afterEvaluate`, from
  `JvmApplicationData.javaHomeProvider`, which defaults to `java.home`. The override wins only because its
  `afterEvaluate` is registered later. The commit confirms that without `afterEvaluate` it lost. If a plugin upgrade
  moves that assignment, for example into task registration or a `doFirst`, the build silently goes back to Gradle's
  JDK. `AbstractProguardTask` also has a `javaHome`, used for the JDK's jmods as library jars, and it is not in the
  list. ProGuard is disabled today (`buildTypes.release.proguard { isEnabled.set(false) }`), but enabling it would
  shrink against Gradle's JDK while shipping JDK 21.

  The approach itself is justified. The DSL's `javaHome` is an eager `String`, so setting it would resolve the
  toolchain for every build. Laziness holds: `checkRuntime`, `createRuntimeImage` and `package*` read the provider,
  while `run`, the tests and compiling don't.
- **Proposed fix:**
  - Add a `doFirst` to `createRuntimeImage` that checks `javaHome.get() == runtimeJdkHome.get()`, or have the desktop
    CI check `JAVA_VERSION="21.` in the built image's `release` file, so a plugin upgrade can't revert this silently.
  - Add `AbstractProguardTask` to the `afterEvaluate` list now, so enabling ProGuard later doesn't regress.

### F13 (Info): Which JDK 21 the toolchain picks

- **Where:** `desktopApp/build.gradle.kts:328` (`javaToolchains.launcherFor { … }`).
- **Notes:**
  - `launcherFor` accepts a JRE, and some JDK 21 builds don't ship `jmods`; Ubuntu's `openjdk-21-jdk` puts them in
    `openjdk-21-jmods`. In those cases `checkRuntime` or `jlink` fails with its own message ("'jpackage' doesn't exist",
    "Module java.base not found"), not the new one. The provider could check for `bin/jlink` and
    `jmods/java.base.jmod` and name the problem.
  - The vendor isn't pinned, so "the same on every machine" means the same major version, not the same build. The
    BUILDING.md wording could say so.
- **CI impact:** None. `build_desktop.yml` runs `setup-java` with `java-version-file: .github/.java-version`, so Gradle
  itself runs on JDK 21. The current JVM is the preferred toolchain, and no download is configured (no foojay
  resolver). A missing JDK fails at once with the new `GradleException`, wrapped by Gradle's "failed to calculate the
  value of property" line, which is clear enough.

## Verdicts

1. **Account display, confirmation and held sync (`5858cff507`, `fed55228da`, `74f7d0c779`): approve with changes.**
   - The design is sound: the single `TrackerManager` seam covers every desktop sync path, a failed lookup is never a
     confirmation, a restart logs out a held tracker before anything can sync, and treating a pasted address with this
     login's `state` as bound is right.
   - Fix F1 before ANSWER 020 is reported as done.
   - F2, F3 and F5 are small and worth fixing in the same pass. F4, F6 and F7 can be fixed or recorded in `ISSUES.md`.
   - Not tried on a device: the real AniList and Shikimori lookups are tested only against a local server.
2. **Companion log tag (`5a055cba6e`): approve.**
   - It is a minimal change inside KMK markers in a file `master` owns, and purely a log-tag bug fix with no behaviour
     change. Nothing on `master` depends on the tag "Companion".
   - It is suitable for the `android-fixes` patch, which is byte-identical in `Logging.kt`. F11 is optional and should
     be applied to both copies together.
   - The `JsSourcesScreenModel` change is correct: `JsSourcesScreenModel.xLogE` resolves to the companion, so the line
     is tagged `JsSourcesScreenModel`.
3. **Browser guard (`af1fdd7f3c`): approve.**
   - Users on macOS and Windows see the same behaviour, apart from an exception now being logged instead of thrown.
     F9 is a small regression only for the migration guide link on Linux desktops without AWT `BROWSE`, and fixing it
     improves every link.
   - F10 is about how strict the guard is. It doesn't let the browser open.
4. **Runtime JDK through the toolchain (`680d65bd0f`): approve.** The lazy toolchain lookup is correct, CI is
   unaffected, and a missing JDK fails clearly. F12 is cheap insurance against a plugin upgrade. F8 applies to its
   BUILDING.md text.

`d19449d827` and `74f7d0c779` (docs): they match the code. Two small corrections:
- PROGRESS.md (point 1) and the KDoc of `DesktopTrackerAccount` say only AniList and Shikimori store an id. Bangumi
  (when the user has no username) and MangaUpdates do too (F1). PROGRESS.md's point 5 already lists MangaUpdates.
- The commit messages and files say "the maintainer's" Mac and Safari (F8).

## Response (Test and release engineer)

| # | Outcome | Commit |
|---|---|---|
| F12 | Fixed. Every task that gets the runtime JDK (jlink / jpackage, `suggestRuntimeModules`, `checkRuntime`, and now `AbstractProguardTask`) has a `doFirst` that compares the JDK it will use with the toolchain's and fails with a message if they differ. Checked by removing the override once: `checkRuntime` failed with that message under `JAVA_HOME` at JDK 27 | `15126131a1` |
| F13 | Fixed. The toolchain's JDK must have `bin/jlink`, `bin/jpackage` and `jmods/java.base.jmod`, else the packaging tasks fail naming the missing file (checked with a JDK 21 copy without `jmods`). The vendor stays unpinned: CI uses Temurin and any JDK 21 works; BUILDING.md says "same major version, not the same build" | `15126131a1` |
| F8 (BUILDING.md part) | Fixed. The section no longer names a particular machine ("Checked on a Mac with JDK 21 and JDK 27 installed") | `15126131a1` |

`createRuntimeImage --rerun` succeeds with `JAVA_HOME` at JDK 21 (lock wrapper) and at `temurin-27.jdk`; the image says `JAVA_VERSION="21.0.13.1"` both times. `spotlessCheck` passes.

## Response (Desktop engineer)

| # | Outcome | Commit |
|---|---|---|
| F1 | Fixed. `DesktopTrackerAccount` asks Bangumi's `/v0/me` (nickname, the user name when one was set, id) and MangaUpdates' `/v1/account/profile` (user name, user id), as it does AniList and Shikimori. A service that gives only a number is shown as "account number 12345" in words (ANSWER 022). Tested against a local server: paths, headers, user name set and not set, no nickname | `40ee82d072` |
| F2 | Fixed. "Not you? Log out" logs the account out at once, before the dialog closes; "This is my account" is ignored while busy or once the login no longer awaits confirmation. Test: order 28, failed without the fix | `70d4ce27d7` |
| F3 | Fixed. Cancel logs out at once but keeps the hold until the login's job ended (released from its completion); a new login of the same tracker waits for the earlier one to end, so the late store and the catch's logout can no longer touch it. Test: order 29 (Cancel after the credentials were stored, then a new login before the cancelled one ended), failed without the fix | `70d4ce27d7` |
| F4 | Fixed. A login that needs no confirmation releases an earlier hold of the same tracker. Test: order 30 | `70d4ce27d7` |
| F5 | Fixed. JSON `null`, a number where a name belongs, a non-object answer or a missing key are an unreadable account, never the name "null"; the confirmation shows the user name and account number under the name (strings in `i18n-kmk` base). Tests: orders 31 (malformed answers) and 32 (texts) | `40ee82d072` |
| F6 | Decided by the Architect (ANSWER 022): the subtitle is dropped; a logged-in row shows the name and a check, like Android's `TrackingPreferenceWidget`. `TrackingUiTest` checks it | `46d3b74a1d` |
| F7 | Fixed. Order 26 also checks `RefreshTracks`, the tracking sheet (the way to `AddTracks`) and `DelayedTrackingUpdateJob.runOnce` while held, and that the queued item is sent after the confirmation; `DesktopInjektTest` checks the `desktop_trackers_held` wiring. Malformed answers: F5. Order 26's negative `delay(500)` stays (a time-based negative, noted) | `79de6fbece` |
| F8 | Fixed (the KDoc; BUILDING.md was reworded in `15126131a1`) | `9d30ed0ff1` |
| F9 | Fixed. On Linux, when AWT cannot browse / open, `DesktopBrowser` runs `xdg-open <address>` (`ProcessBuilder`, the address one argument, a few seconds' wait, errors logged) through a new hook, `systemCommand`, which the test guard blocks. `DesktopTheme` now provides the `LocalUriHandler`, so screens rendered outside `KomikkuApp` use it too. TESTING_LINUX.md says what to check. Test: `DesktopBrowserTest` | `5e220e3540` |
| F10 | Fixed. `TestIsolation` records every attempt (any thread) as well as throwing, and `DesktopDataDirTeardown` fails the class in `afterAll`; the guards are installed before the test instance is constructed (`TestInstancePreConstructCallback`). Test: `DesktopBrowserGuardTest` (another thread, the opener command, class initialization, the `afterAll` check) | `f9f3f19920` |
| F11 | Fixed: the simple name is checked before `enclosingClass`. The `android-fixes` patch is to be regenerated by the Upstream integrator | `be9ef50240` |
| F12, F13 | Test and release engineer (above) | |
