Status: Test and release engineer — done: the pin cache, its messages, expiry and re-pin steps ("A pin can vanish upstream"), run 46120905511 read, R.2 fixed (15/15) and sent to master as a patch (ANSWER 015), ANSWER 013 signing and pinning, Linux notification smoke, compat tests on Windows, Windows test teardown fixes, ChapterCache reflection in one helper behind a test, MangayomiSourceStoreTest flake fixed (20/20), Linux smoke without the menu folder workaround, macOS smoke design note, Windows notification smoke row, RPM install/upgrade/erase step, UI smoke in the smoke job (passed locally on macOS) — left: the next CI run (Windows tests, Linux notification and menu entry rows, the new Windows notification and RPM rows, the first UI smoke run on the three packaged apps), the product bugs listed below (other owners)

# Desktop CI: test and release notes

The Test and release engineer's working file (INSTRUCTION 006): results of the desktop CI runs, open CI findings and
designs not built yet. Forge folds what matters into PROGRESS.md / HANDOVER.md.

## A pin can vanish upstream (ANSWER 019)

The real extensions of `.github/desktop-test-extensions.txt` are fetched by the commit of Keiyoushi's `repo` branch that
the list pins. Keiyoushi rewrites that branch's history and drops extensions: on 2026-11-28 it removed Hiperdex and
the pinned commit `37749703` answered 404 for every APK (run 46469503188). The script now reports the two failures
apart (`desktop_test_extensions.sh`, test: `desktop_test_extensions_test.sh`, run by `pr-check`); both fail the job
before anything is loaded.

**The pin cache (INSTRUCTION 034, ANSWER 036, `6c2fb74b84`).** `extension-check` keeps the pinned APKs in the Actions
cache: one entry, key `real-extensions-v1-<SHA-256 of the sorted pin hashes>`, folder `real-extension-cache` holding
`<sha256>.apk` files, shared by the four runners (`enableCrossOsArchive`). The steps, all before the self-test:
key → `actions/cache/restore` (on a miss, the newest older entry by the prefix `real-extensions-v1-`) → `fetch` with
the cache folder → `actions/cache/save` (skipped after an exact hit). A cached file is used only after its SHA-256 is
checked; a pin found there is not downloaded, upstream is only probed (`index.pb` and the APK's first byte). After every
line passed, the folder holds only current pins, each re-hashed, and only then is it saved; a failed `fetch` saves
nothing. So a pin upstream lost keeps passing from the cache, also across a re-pin of another extension (the prefix
restores the old entry, the gone pin comes from it and goes into the new entry; tested in
`desktop_test_extensions_test.sh`, "re-pin: …").

| Message | Exit code | Meaning | What to do |
|---|---|---|---|
| `upstream file gone, tested from cache; re-pin when convenient` | 0 (warning, also in the job summary) | upstream lost the pin's commit or APK; the job used the verified cached copy | **maintenance, not urgent**: re-pin within the week (see "Expiry") |
| `upstream not checked` | 0 (notice) | the probe got no answer or a 5xx; the cached copy was verified | nothing |
| `PINNED FILE GONE` | 3 | the pinned commit or APK answers HTTP 404 and the cache has no copy (`pin`: a package is not in the head's `index.pb` any more) | **maintenance**: re-pin |
| `HASH MISMATCH` | 4 | the APK downloaded from the pinned commit has another SHA-256 than the list (a cached copy with another hash is only a notice: it is deleted and downloaded again) | **alarm**: possible tampering; re-run the job once (a truncated transfer is the one innocent cause), and if it repeats do not re-pin blindly |
| `signer …, expected …` (self-test, `--self-test-signer`) | self-test fails | an APK is not signed by the certificate of the list's `signer` line | **alarm**: never re-pin past it; find out why first |
| `the list line is wrong` | 1 | the list names an APK that its commit's `index.pb` does not have; a commit's index never changes, so the line was wrong when it was written (a hand-edited version, another package's name) | fix the line |
| `must be a folder of its own` | 1 | `fetch`'s cache folder is its target folder, holds it or lies inside it | fix the call |
| any other (`download failed (HTTP 503)`, no network, a malformed list) | 1 | not the pin's fault | re-run the job |

A commit's `index.pb` and release assets do not change, so a hash mismatch for a file that still resolves is never
routine: find out first whether the release asset was replaced (compare the asset's upload date and the release's
commit in `keiyoushi/extensions`) before touching the list.

**Expiry.** GitHub evicts a cache entry that no run has used for seven days (a restore counts as use). This branch is
pushed in bursts, so after a quiet week the entry is gone, and a pin upstream lost in the meantime fails as
`PINNED FILE GONE` (exit 3) on the next run, as before the cache. Then re-pin as below; nothing else is needed (the next
green run saves a new entry). There is deliberately no scheduled keep-alive job (ANSWER 036). Entries are scoped to the
branch that saved them (and readable from branches and pull requests based on it); once the workflow is on `master`, its
weekly scheduled run uses the default branch's entry.

On the first run that saves a new key, the four runners race for it: three of them warn that they could not save (an entry already exists). That is expected, not a pin problem; the next run must show "Cache restored from key" on all four, Windows included.

Re-pinning (a reviewed commit, nothing is loaded while doing it; routine when only hashes change):

1. `bash .github/scripts/desktop_test_extensions.sh pin .github/desktop-test-extensions.txt` prints every pin line for
   the current head of the `repo` branch (APK file name and SHA-256 computed from the download) and leaves the `signer`
   line out; a package that is no longer in the index fails with `PINNED FILE GONE ... removed upstream`. Replace only
   the lines you mean to change; a pin that still works may keep its old line.
2. For a removed extension pick a replacement of the same kind (the list's comment says which kind each one covers),
   from `index.json` of that commit: content warning `CONTENT_WARNING_SAFE`, one language, `theme` in its
   `build.gradle.kts` in `keiyoushi/extensions-source` (`gh api repos/keiyoushi/extensions/contents/index.json?ref=<commit>`),
   and a site that does not sit behind Cloudflare (`curl -sI <homeUrl>`: no `server: cloudflare` / `cf-ray`). The line
   is the package, the commit, the SHA-256 and the APK name, taken from the script's output.
3. Run `fetch` into a scratch folder (it verifies the hashes) and check the signer of each new APK:
   `apksigner verify --print-certs <apk>` (Android build tools); the certificate's SHA-256 must equal the list's
   `signer` line. Another signer: stop and ask; never change the `signer` line in a re-pin. If the extension is new to
   the list, also `./gradlew :desktopApp:extensionLinkCheck --args="<folder> --all-checks"` (verified classes, source
   created).
4. Commit the list alone (`ci(kmp): Re-pin ...`), with the old and new commit in the message. Review the diff of the
   list as a reviewer would a dependency bump: the commit should be one that `keiyoushi/extensions` has on its `repo`
   branch, and the commit, hash and APK name (it carries the version) columns of kept packages change; the `signer`
   line does not.
5. Push and let `extension-check` run: the new key misses, the prefix restores the old entry (unchanged pins, also one
   upstream lost, come from it), only the new pins are downloaded, and the first green run saves the new entry. Nothing
   to clean: the old entry expires after seven days unused.

Pins on 2026-12-02: Kagane, MangaDex, Weeb Central, Shonen Jump+ and Sleepy Translations (the Madara-theme source,
replacing Hiperdex), all at `5240c257`.

## Ten consecutive green smoke runs (ATLAS_INSTRUCTIONS.md ANSWER 005 item 1 and ANSWER 019 item 3)

The rule: the smoke jobs stay non-blocking and `release` depends only on `package` until the smoke test has been green
on ten consecutive runs (also written at `smoke` in `build_desktop.yml`). Counted here as: a completed run of
`build_desktop.yml` on `multiplatform` in which every `Smoke test (...)` job (ubuntu-24.04, windows-2022, macos-15)
succeeded; a run cancelled by a newer one has no verdict (it neither counts nor breaks the streak); the first run that
completed with a smoke failure ends the streak. Read from `gh run list --workflow build_desktop.yml --branch
multiplatform` and the jobs of each run on 2026-12-02 (nothing was started for this).

**Current streak: 1.** Run 46474679952 (`84ccc7600e`, 2026-11-30): all three smoke jobs passed. The run before it with a
verdict, 46469503188 (`5ddbb6aae6`), failed on Windows and ended the previous streak.

| Run | Commit | ubuntu | windows | macos | Verdict / why |
|---|---|---|---|---|---|
| 46704832481 | `616f9dd3cd` | pending | pending | pending | in progress when read (the commit adds only the pin-script messages) |
| **46474679952** | `84ccc7600e` | pass | pass | pass | **green** (streak 1) |
| 46469503188 | `5ddbb6aae6` | pass | **fail** | pass | Windows: "No second instance after the redirect start" (the row counted a process the start had not added; fixed by `84ccc7600e`). The four real-extension jobs failed too (Hiperdex 404), not a smoke job |
| 46466142453 | `e3157dbe99` | | | | cancelled |
| 46150990197 | `82fec15fcf` | pass | fail | pass | Windows: `komikku://` handler not registered (the second jpackage run's input was gone, fixed in `1b9d0d4983`) |
| 46149598387 | `77901f0b62` | fail | fail | pass | Linux and Windows: no package artifact (the package job failed) |
| 46147854767 | `6578e66e5f` | fail | fail | pass | same: no package artifact |
| 46143782567 | `dbfa6d680f` | fail | fail | fail | the UI smoke failed on all three (`UI-SMOKE FAILED`) |
| 46142224781 | `34f86286b3` | pass | pass | fail | macOS UI smoke failed |
| 46139150350 | `48055a2d71` | fail | pass | fail | Linux: `rpm -i` failed (the RPM step); macOS UI smoke |
| 46135595865 | `f9024b3392` | fail | pass | | Linux: no package artifact; no macOS smoke job yet |
| 46132077598 | `a997a4421c` | pass | pass | | green before the macOS smoke job existed; ended by the next run |
| 46129485116 | `ea25e0b649` | fail | pass | | Linux: no package artifact |
| 46120905511 | `2ee84bfca1` | fail | pass | | Linux: `apt-get` install failed (menu folder, fixed) |

(Runs 46147186423, 46146829905, 46146534941, 46142158390, 46139091583, 46138371261, 46136980683 and 46134950153 were
cancelled; 46117892032 and 46099469363 predate the smoke job's first verdict.) Run 46132077598 was green on the two
jobs it had, but the macOS smoke job joined afterwards and is part of the rule here, so it does not count towards the
streak.

**What is needed for ten:** nine more completed runs, each with the three smoke jobs green, on this branch's commits
as they are, and no run in between with a smoke failure (else the count restarts at zero). In practice:
1. Run 46704832481 completing green makes it 2. It is on `616f9dd3cd`, which does not contain the Sleepy Translations pin,
   the release flag for the Windows installer or this note: the next run after those commits is the first to run them.
2. A run is started by a push that changes `.github/desktop-build-trigger` (or a manual dispatch), and a newer push
   cancels an older run's packaging: start the next only after the previous one finished, and do not push while one
   is running if it is to count. At the pace of one run per few commits that is about a week of work, not a matter of
   running the same commit nine times: the streak is meant to show that the commits that land stay green.
3. Anything that fails once is investigated before the next run (the table's reasons above were all product or script
   bugs, none a hosted-runner flake), so a failure resets the count by itself, it is never re-run until green.
4. After ten: `release` gets `smoke` in its `needs` and `continue-on-error` is removed from the job (a change in
   `build_desktop.yml`, owned here; an Architect decision to flip it is not needed, ANSWER 005 item 1 says so).

## Release builds need the Windows URL handler (REVIEW_REDIRECT.md 4.2, `171bd64687`)

`desktopApp/packaging/windows/url-protocol.gradle.kts` runs jpackage a second time to add the `komikku://` and
`tachiyomisy://` registry keys. If that run fails: a branch build keeps the first installer with a warning (the
Windows smoke row "komikku:// handler registered" then fails); a release build fails and leaves no installer. "Release
build" is `packageReleaseMsi` / `packageReleaseExe`, or any Windows package task with
`-Pkomikku.requireUrlProtocol=true`. The workflow runs `packageDistributionForCurrentOS`, which uses the non-release
tasks, so its Package step passes that property whenever the plan job's release mode is not `none`. Checked on the Mac
with a scratch Gradle project that applies the real script to fake package tasks and a jpackage that exits 1 (all four
combinations behaved as above); not run on a Windows runner (a release-mode run is the first to take the new branch,
and on a working second run it changes nothing). The property takes `true` / `false` in any case and fails the build on any other value (a typo
must not turn the check off), and it is an input of the package tasks, so adding it re-runs a task that was up to date
(both checked in the scratch project).

## Run 46132077598 (`a997a4421c`: the Windows test fixes, before `0517ff5675`)

| Job | Result |
|---|---|
| Package (all four), real-extension self-test (all four) | passed |
| Smoke, Linux | passed, every row, including the notification rows: C (no service: exit 1, as planned), the plain self-test posting no `Notify`, A (`notify-send`) and B (`gdbus`) with the expected app name, title and escaped body on the bus, and the same body from both. Still with the old menu-folder workaround (`d776182683` is not in it) |
| Smoke, Windows | passed, every row |
| Desktop tests (windows-2022, non-blocking) | failed: 484 tests, **4 failed** (48 in run 46120905511), 1 skipped; `:desktop:android-compat:test` 60 tests, 0 failed. The 4 are the two product bugs below and nothing else: `DesktopSingleInstanceTest` busy dialog path (`C:"Users"…`), `DesktopExtensionManagerTest` "loads the installed extensions" (3 jars, 1 expected) and the teardown of it and `ExtensionsUiTest` (only `extensions/jars/*.jar` locked). Once those are fixed the job can become blocking |

- Menu folders on the Linux runner (`logs/menu-folders.log`): `/usr/local/share/applications` is in the image, and
  `/usr/share/applications` existed before the install (created during the job, apparently by the test tools'
  packages). So this runner never has "neither folder"; the original failure (run 46120905511) came from the missing
  `desktop-directories` folder, which postinst now handles. The new rows check the entry wherever it went.
- Both smoke logs still have 1 line (F1 not in this build); the "no error line" checks stay weak until it is.

## Run 46120905511 (`2ee84bfca1`, trigger run 14)

| Job | Result |
|---|---|
| Package: Linux, Windows, macOS ARM, macOS Intel | passed |
| Self-test with real extensions (`extension-check`), all four | passed: the 4 pinned APKs downloaded and verified by SHA-256, `SELF-TEST PASSED`; token `contents: read` only |
| Link check of the Keiyoushi catalogue (`extension-breadth`) | passed: 1699 extensions checked, 0 download failures, report in the artifact |
| Desktop app (compile + tests) (`pr-check`) | skipped, as it should be on a push: it runs on pull requests only, not seen running yet |
| Smoke, Windows | passed, every check, including the second start (exit code 0, window restored, no second window), the library compared with the start and More screens, the checksum count and the log allow-list (nothing needed it) |
| Smoke, Linux | failed at the install: the package's post-install script (`xdg-desktop-menu install`) exits with 3, "No writable system menu directory found"; fixed in the smoke script (below) |
| Desktop tests (windows-2022, non-blocking) | failed: 484 tests, 48 failed, 1 skipped (60 of 470 in run 46117892032) |
| Attach to release | skipped (not a release run); the artifact allow-list is not exercised before a release run |

- Linux smoke fix (`fd0807e357`): before the install the script creates `/usr/share/applications` when the runner lacks
  it (a desktop system has it) and records the folders and `sudo`'s `XDG_*` variables in `logs/menu-folders.log`. The
  existing "Menu entry registered" row then shows whether the post-install script registered the entry. A product note
  for the Windows and Linux engineer: jpackage's post-install script fails the whole install on a system without that
  folder (a minimal or headless system); low, since desktop systems have it.
- The real-extension job prints the self-test report twice (the launcher's stdout, then the report file, which the step
  prints because the Windows GUI launcher can drop stdout). Cosmetic, left as is.
- The Windows app log of the smoke run had one line (the single-instance hand-over); the automatic backup error of run
  46117892032 (R.1) did not appear. That proves nothing: a fresh start writes no log file (F1, Shared-code engineer),
  so the "no error line" checks pass on a nearly empty log. Check the line count again once F1 is in.

## R.2: `ReaderWidePagesUiTest` "rotate wide pages to fit" (two causes, fixed: `0a77c5bc21`, `d091fc9108`)

- **Which wait:** the Linux test report of run 46117892032 (artifact `desktop-test-report-linux-X64-…`) has the full
  trace: line 207, the wait for the wide page (`page-2`) to be taller than wide. Everything before it took about 1.4 s,
  so the page was shown and stayed wrong for 15 s; slowness alone does not explain it. In the last 17 desktop runs it
  failed once (the other UI test failures were other tests, once each).
- **Not reproduced by load:** 10 runs of the class under 6 busy loops on this Mac, and runs with the wide page's
  download delayed by 0.3 / 1 / 3 s, all passed.
- **Cause (Android code, `HttpPageLoader`, also on `master`):** two reader threads (`eh_reader_threads`, default 2)
  take pages from one priority queue, and a page can be in it several times (every `loadPage` caller queues it: the
  paged viewer's preload of the neighbours and its shown slot, plus the `preloadNextPages` of earlier pages). A thread
  skips an entry only when the page is no longer `Queue`, and it marks the page as downloading only after a chapter
  cache lookup. Two threads that take the page within that window both download it. The chapter cache's editor goes
  to the first; the second one's `putImageToCache` gets no editor and returns without writing, and that thread sets
  the page's stream and `Ready` while the image is not in the cache. The desktop reader decodes on `Ready`, gets
  `FileNotFoundException` and shows the error placeholder; the first thread's later `Ready` changes nothing (same state),
  so the page never decodes again. Likelier on a cold JVM (first test of a fresh test JVM, first cache access), which
  is where it failed. Android's reader has the same path (decode on `Ready`).
- **Shown deterministically:** a scratch test holding the chapter cache's lock while two `loadPage` calls queue the
  same page: both threads download it (2 requests) and at the first `Ready` the image file does not exist
  (`FileNotFoundException …/chapter_disk_cache/<key>.0`), final state `Ready`.
- **Fix (`0a77c5bc21`, `HttpPageLoader`, KMK block):** a set of the pages a reader thread is loading now; a thread that
  takes a page another thread is loading skips that entry, and one that gets it after the other finished loads it only
  while it is still `Queue`. No test was loosened. `HttpPageLoaderRaceTest` (desktopApp) is the scratch test made
  permanent: it failed before the fix (2 image requests, `Ready` before the file existed) and passes after it.
- **Repeated runs** (`.git/forge/gradlew-locked`, JDK 21, a clean worktree of `HEAD` plus the fix, each run a fresh
  Gradle test JVM with `--rerun --max-workers=2`, two busy loops beside it): the whole reader test package
  (`app.komikku.desktop.reader.*`, 48 tests incl. `ReaderWidePagesUiTest` and `HttpPageLoaderRaceTest`) **15 of 15
  passed**. Gates on that tree: `:app:spotlessCheck`, `:desktopApp:spotlessCheck`, `:app:verifyBorrowedSources` passed.
- The same race exists on Android (`master`). ANSWER 015: it goes to `master` as
  `docs/kmp-desktop/android-fixes/httppageloader-race.patch` (for #2023), with a new unit test
  (`HttpPageLoaderTest`, failed before the fix, 5 of 5 after); it stays on `multiplatform` meanwhile, listed as a
  temporary difference in UPSTREAM_AUDIT.md 7.2.

### Second cause (2026-12-02): the page slot kept the previous page's status (`d091fc9108`)

- **Seen:** twice in full `:desktopApp:test` runs on this Mac under load (never alone, 9 of 9 isolated reruns passed).
  The message of `6803bf2dbe` said: page 3 downloaded (`3 · 100%`, image in the chapter cache and on disk) but its
  slot still showed the placeholder after 15 s. So the loader had finished and the reader never decoded the page.
- **Cause (desktop code, `ReaderPageContent.kt` `rememberPageImage`, `7c2e3e68f2` lines 77-79):** the paged viewer
  shows the next page in the *same* slot after a page turn. `status by page.statusFlow.collectAsState()` and the
  `produceState` that decoded the image both keep their state across a change of `page` (Compose's `produceState`
  remembers its value without a key), so for a frame after the turn the slot's `status` still held the previous
  page's `Ready`. The decode was keyed on that composed `status`, but its body read the live one. When the next page
  was still downloading at the turn and finished before the following recomposition, the producer ran once, read
  `DownloadImage` and set `Loading`; the page's `Ready` then equalled the stale `Ready` key, so no new producer
  started and the page stayed on its placeholder for good. Under load the gap between frames is longer, which is why
  it showed only in full runs. Two smaller effects of the same carry-over: for one frame the slot handed the previous
  page's image to the new page (its size was not reported for the new page: `LaunchedEffect(decoded)` in
  `ReaderViewers.kt` did not relaunch for the stale image), and `rememberAnimationFrames` could keep playing the
  previous page's frames, possibly caching wrongly sized frames under the next page's key.
- **Shown:** a scratch log of page status changes and decodes on a failing run: the slot changes to page 3 while it
  downloads, one producer run reads `DownloadImage`, page 3 is `Ready` 1 ms later and no producer runs again.
- **Fix (`d091fc9108`):** the image state is remembered per page (`remember(page)`, seeded from the decoded-page cache
  when the page is ready), and one coroutine per page and decode width follows the page's status flow with
  `collectLatest`, acting on each status as it arrives (no status read in composition decides a decode). The
  animation frames are remembered per page and decoded image the same way. No timeout or test was changed.
- **Test:** `ReaderPageSlotTest` (3 tests): a page that becomes ready between two frames after a page turn is shown
  (frame-controlled, no timing); a turn never hands the previous page's image to the next page; a turn never plays the
  previous page's animation. All three failed before the fix (the first by timing out on the placeholder, as on this
  Mac) and pass after it.
- **Under load** (16 busy loops on the 8-core Mac, the rotate scenario repeated in one JVM with cold caches each time,
  page 3's response delayed so it lands near the turn; scratch test, not committed): delays 0-480 ms, 150 runs: 2
  failures before, 0 after; delays 30-70 ms, 150 runs before: 10 failures, all on the placeholder; 300 runs after:
  0 failures. The real classes (`ReaderWidePagesUiTest`, `ReaderPageSlotTest`, `ReaderAnimatedPagesTest`,
  `ReaderUiTest`) under the same 16 busy loops, each run a fresh Gradle test JVM: 3 of 3 passed. Full
  `:desktopApp:test` after the fix: 127 classes, 646 tests, 0 failures, 1 skipped. The scenario without a delay
  passed 200 of 200 before the fix (the window is about a frame wide), which is why repeating the class never found it.
- **Android (`master`):** not affected; this is the desktop reader's Compose code, Android's reader has no such slot.

## ANSWER 013 (signing and what CI downloads)

- (i) `8802da8132`: the macOS key is imported with `-T /usr/bin/codesign`, partition list `apple-tool:,apple:,codesign:`,
  never `-A`. From the Compose plugin code (read in 1.12.2): `MacSigner` signs with `/usr/bin/codesign` and only reads
  the certificate with `/usr/bin/security`; notarization (`xcrun notarytool`, `stapler`) and the DMG tools do not use the key.
  BUILDING.md "Signing" marks it untested and has the first-signed-build checklist (expected error if a tool is missing:
  `errSecInternalComponent` / `User interaction is not allowed.`; fix: one more `-T <path>`).
- (ii) `c2897cd5fe`: **the workflow downloads WiX and points the plugin at it.** The plugin's own `downloadWix` task
  fetches `wix311-binaries.zip` without any check and keeps it in the Gradle user home (which setup-gradle caches). The
  Windows `package` job now downloads WiX 3.11.2 (`wix3112rtm`), checks SHA-256
  `2c1888d5d1dba377fc7fa14444cf556963747ff9a0a289a3599cf09da03b9e2e` (computed here and found in 80+ public build
  scripts, e.g. PyOxidizer, Mozilla VPN), unpacks it and sets `WIX_PATH`, with which the plugin creates no download task.
  The step was run locally with PowerShell 7: correct hash passes and writes `WIX_PATH`; a wrong hash fails before
  unpacking. Not yet run on a Windows runner.
- (iii) `c2897cd5fe`: BUILDING.md "What CI downloads and runs" (one table). Also added `verify-signature: true` to the
  three `setup-java` steps (Adoptium's GPG signature when a JDK is downloaded). **Open, for a decision:** the Gradle
  distribution has no `distributionSha256Sum` (9.3.1: `b266d5ff6b90eada6dc3b20cb090e3731302e553a27c5d3e4df1f0d76beaff06`)
  and there is no `gradle/verification-metadata.xml`; both files are shared with the Android build on `master`.
- `f4f40f3fac`: BUILDING.md "Data directory" lists `instance.lock` and `instance.port` (Forge 14:41 (a)).

## Smoke and Windows test job additions

- `eda09f3d3f`: the Linux smoke job runs `--self-test-notify` as WINDOWS_LINUX_TEST_PLAN.md section 5 describes, after
  the window checks: run C without a notification service (exit 1 and a `FAIL system notification` line expected), then
  dunst installed, the plain self-test (exit 0, no `Notify` call on the bus), A (`notify-send`) and B (`=gdbus`) with
  exit 0 and the exact `OK … (accepted)` line, the `Notify` call's app name, title and escaped body pieces, and the same
  body from both. Each run on its own `dbus-run-session` with `dbus-monitor`; one difference from the plan's function:
  it also takes the screenshot inside the session, because dunst ends with that bus. Checked locally only with stubs
  (control flow and the monitor-log parsing); the first real run is the next CI run.
- `beb64681cb`: the Windows smoke job runs the installed launcher's `--self-test=<report> --self-test-notify` after
  the window and log checks, on a data folder of its own (`komikku-smoke-notify-data` under `RUNNER_TEMP`). On Windows
  that is the tray balloon through the app's temporary tray icon (held 8 s, then removed). Row "Notification through the
  temporary tray icon": PASS on exit code 0 and the report's `OK   system notification: tray message shown through a
  temporary tray icon …` line (the detail repeats it); FAIL with the exit code and the report line otherwise (`FAIL
  system notification: no system tray …` / `the temporary tray icon could not be added` / `TrayIcon.displayMessage
  failed` / `timed out`), or after 120 s. Windows does not report whether the toast appeared: `screenshots/notify-<n>.png`
  (every 3 s while it runs) are the evidence. An INFO row lists any other self-test check that failed (they also make
  the exit code non-zero). Replaces the "not observed yet" row. Not run locally (no PowerShell here).
- `b41da27746`: new step "RPM install, upgrade and erase (Linux)" in the smoke job (`desktop_smoke_rpm.sh`, after the
  .deb smoke test, also when it failed; job timeout 30 → 45 min). In `fedora:45` pinned by digest: the RPM's
  requirements installed with dnf, then **every menu folder removed** (`/usr/{,local/}share/{applications,
  desktop-directories}`, the INFO row lists which existed), then rows: "Install (rpm -i)" exit 0 and no `scriptlet
  failed`, the post scriptlet's `komikku: …` message as INFO (expected: "menu entry copied to /usr/share/applications"),
  "Launcher installed", "Menu entry installed without menu folders" (where it is); "Upgrade to the same package (rpm -U
  --replacepkgs)" and "Menu entry kept…" (the old preun runs with `$1 = 1` after the new post); "Upgrade to a higher
  release (rpm -U)" with the package rebuilt by `rpmrebuild --release=999` and "Menu entry kept…" (INFO "not run" if
  the rebuild itself fails); "Erase (rpm -e)" exit 0, "Package gone", "Launcher removed", "Menu entry removed". Its own
  table in the job summary and `rpm/` in the smoke artifact. Not run locally (no docker here); `rpmrebuild` 2.21's
  options checked in its source.
- `bc638dbc1f`: run 46139150350's RPM step failed at `rpm -i` (exit 1, "package komikku-1.14.2-1.x86_64 does not
  verify: no signature": Fedora 45's rpm refuses unsigned packages; queries were fine). Install and both upgrades now
  use `--nosignature`; INFO "Package signature" records `rpm -i --test` without it, INFO "dnf install ./<rpm>" what
  dnf says (after the erase; removed again if it installed). BUILDING.md "Installing on Linux". Signing: Atlas.
  The same run's macOS UI smoke failed at start ("The window is 1024x684, not 1280x800": small runner screen), with
  the Shared-code engineer.
- `7764a4d3d4` + `79eda2e4be`: the Shared-code engineer's `--ui-smoke` mode (`845a951ea8`, `e2c51de197`) in the smoke
  job, after the other smoke steps and also when they failed. Linux: the .deb installed again (the smoke script
  uninstalled it), `JAVA_TOOL_OPTIONS=-Djava.io.tmpdir=$RUNNER_TEMP xvfb-run -a -s "-screen 0 1920x1080x24" <launcher>
  --ui-smoke=smoke-output/ui-smoke/report`. Windows: the .msi unpacked as an administrative image (as `extension-check`
  does), `Komikku.exe` through `Start-Process -PassThru` with `WaitForExit`, `java.io.tmpdir` = `RUNNER_TEMP` (TEMP is
  an 8.3 short path there), the screen raised to 1920x1080 when smaller than the mode's 1280x800 window. macOS: a new
  `macos-15` matrix entry that runs only this (the .app copied from the .dmg as `extension-check` does; no install smoke
  on macOS yet). Killed after 480 s (the mode's watchdog is 300 s). Rows in a table of their own ("Desktop UI smoke
  (<OS>, --ui-smoke)"): "Exit code" (PASS on 0; FAIL names 1 step/network/shutdown, 2 refused, 3 watchdog, other =
  launcher or JVM failure, or killed), "Report result" (PASS on `UI-SMOKE PASSED`, else the last line), "Steps" (PASS
  "all 13 passed"; FAIL with up to three failing steps as `<name>: <detail> (until: <condition>)` and the report's
  failure line), "Network attempts" (PASS on 0, FAIL with the count and up to three URIs), INFO "Environment" (render
  api, window, scale), "Report folder" (screenshot count, log and accessibility file), "Refusal" when there was one;
  Windows also INFO "Screen". The report folder is in the smoke artifact under `ui-smoke/report/`. Job timeout 45 → 60
  min. **Checked locally on macOS** (Apple silicon, the app image from `:desktopApp:createDistributable` at
  `9b5c9d811c`, through `desktop_ui_smoke.sh`): exit 0, all 13 steps passed, 0 network attempts, 13 PNGs + log +
  accessibility file, 12 s. Both scripts also run against a stub launcher for the passed, failed, refused, missing and
  hanging cases (the .ps1 with PowerShell 7.7 on macOS, its Windows-only screen part stubbed), with the same rows.
- `8d5972ae2f`: the `windows-test` job runs `:desktopApp:test :desktop:android-compat:test --continue` and uploads both
  modules' reports.

## Windows unit test failures (run 46120905511: 48 of 484)

| Group | Tests | Cause | Fix |
|---|---|---|---|
| Teardown: open database and chapter cache | 36 classes (`executionError`, `Failed to close extension context`) | `@TempDir` deletion: `databases/tachiyomi.db{,-shm,-wal}` and `cache/chapter_disk_cache/journal` still open (the Injekt graph's SQLite driver and `ChapterCache`'s `DiskLruCache`); Linux and macOS delete open files, Windows does not | `DesktopInjekt.onOpened` / `closeOpenFiles()`: the DI module registers the database driver, the network cache, the chapter cache (its private `diskCache` closed by reflection: `ChapterCache` is master's file and must stay identical; ANSWER 015: all of it in `ChapterCacheReflection`, behind `ChapterCacheReflectionTest`, `c3c4df0f7f`) and the Coil disk cache when they are created; `DesktopDataDirTeardown` closes them after stopping the writers. A location already deleted is skipped (`e10450b554`) |
| Teardown: network cache outside Injekt | `DesktopNetworkTest` (2), `DesktopWebViewTest` (2), `DesktopCloudflareInterceptorTest`, `FlareSolverrBackendTest` | their own `DesktopServices` / `NetworkHelper`: `network_cache/journal` open | the tests close `client.cache` after use (`3934443c74`) |
| Teardown: Coil disk cache | `JsSourceBrowseUiTest`, `ExtensionsUiTest` (with others) | `cache/image_cache/journal` open | registered in `KomikkuApp`'s image loader factory (`e10450b554`) |
| Child process log | `DesktopSingleInstanceTest` "two data folders run side by side" | the child JVM's stderr went to `child-0.log` in `@TempDir`, still locked at deletion | the child's stderr is read through a pipe into memory (and shown when an awaited line is missing) (`30f75ccd5b`) |
| Unclosed reader | `DownloadManagerTest` "pending deletion" (Forge 14:56 (c)) | test 1 read `ComicInfo.xml` with `reader().readText()` without closing it; Windows then cannot delete chapter 1 | `use { it.readText() }` (`30f75ccd5b`) |
| Report line ends | `DesktopSelfTestTest` | `\r\n` in stack traces | already fixed in `91d30f188f` (Windows and Linux engineer) |
| **Product bug** | `DesktopSingleInstanceTest` "does not answer within two seconds" | the busy dialog shows `C:"Users"…` : `DesktopLocalize.kt`'s `fixed()` (moko-resources workaround) replaces every `\` with `"` **after** formatting, so every argument with a backslash (every Windows path in a message) is mangled. Owner: Shared-code engineer. Fix idea: apply the workaround to the resource text before formatting, not to the arguments | not fixed |
| **Product bug** | `DesktopExtensionManagerTest` "a new manager loads the installed extensions from disk" (3 jars, 1 expected) and that class's / `ExtensionsUiTest`'s teardown (`extensions/jars/*.jar` open) | the class loaders of replaced or uninstalled extensions are never closed, so on Windows `pruneJarCache` cannot delete their converted jars: they pile up in `extensions/jars/` after each update. Owner: Extension runtime engineer. Fix idea: close an extension's `ExtensionClassLoader` when it is unloaded / replaced, before pruning | not fixed |

Also found: `NetworkHelper.clientBuilder()` (KMK, Android too) builds a new `okhttp3.Cache` on the same
`network_cache` folder for every client it builds (`client` and each `clientWithTimeOut()`); two `DiskLruCache`s on one
journal can corrupt it. Owner: Shared-code engineer; not changed here.

Local check (macOS cannot reproduce Windows locking): a scratch copy of `DesktopDataDirTeardown` listed, with `lsof`,
the files under the test data folders still open after the teardown. Before the fix: the database and journals as on
Windows; after (with the committed code, chapter cache closed by reflection): only the extension jars of the product
bug above. Gates and `:desktopApp:test` on that tree (`.git/forge/gradlew-locked`, JDK 21): Spotless, borrowed sources,
462 tests, 0 failed, 1 skipped.

**What remains red in `windows-test` until the two product bugs are fixed:** `DesktopSingleInstanceTest` "does not
answer within two seconds" (busy dialog path) and `DesktopExtensionManagerTest` (stale jars, plus its and
`ExtensionsUiTest`'s teardown on the open jars). Everything else in the run's 48 should pass; the next CI run shows it.

`DesktopNetworkTest` with other tests' cookies (Forge 14:41 (b)): the master merge already clears the shared cookie
store before each test in that class; left to the merge, not changed here.

## `MangayomiSourceStoreTest` "uninstall removes the source and its files" (fixed, `0517ff5675`)

- **Failure** (run 46129485116, Linux `package`, 1 of 477): Gradle's line 322 is the `runBlocking` call (coroutine
  stack trace recovery); the HTML report has the real line, 326: `store.sources.value.shouldBeEmpty()` right after
  `store.uninstall(ID)`, "List should be empty but has 1 elements, first being: Fixture JS".
- **Cause (test):** `MangayomiSourceStore.sources` is `combine(loaded, showNsfw).stateIn(scope)`: it follows a change
  of the loaded sources on the store's scope (`Dispatchers.IO`), after `uninstall` returned, not before. The test read
  `.value` at once; it usually passed because nothing else was running. Not the ordered tests sharing state: nothing
  else writes the loaded sources after the first load. Shown deterministically with a scratch test (not committed)
  whose store scope runs on one thread kept busy during `uninstall`: `installed` was already empty, `sources.value`
  still held the source, and it emptied once the thread was free. No product caller reads `sources.value` (the source
  managers collect the flow).
- **Fix:** the test waits for the expected list (`sourcesWhere`, at most 5 s, as the class already did after the
  first install and the NSFW switch) after install, update and uninstall; the same race was in three more reads (the
  update's new source, the NSFW update, the update after the storage failure). Nothing was relaxed: each check still
  requires the same list.
- **Repeated runs** (`.git/forge/gradlew-locked`, JDK 21, fresh test JVM each with `--rerun`, two busy loops beside
  it): **20 of 20 passed** (16 tests each). `:desktopApp:spotlessCheck` passed.

## `MigrateMangaUiTest` "migrate now moves the read state…" (fixed, `e8e46dd09e`)

- **Failure** (run 46129485116 attempt 2, Linux `package`): `IllegalArgumentException: Detected multithreaded access to
  SnapshotStateObserver` from `FlushCoroutineDispatcher.performRun` on `DefaultDispatcher-worker-1`; below it
  `MigrationListScreenModel.removeManga` (IO) → `updateMigrationProgress` → `navigateBack` → `Channel.send`, which
  resumed the composition's collector *unconfined* on that worker.
- **Cause (test harness):** the deprecated v1 `runDesktopComposeUiTest` runs on `UnconfinedTestDispatcher`, and the
  Compose test's `FlushCoroutineDispatcher` launches its frame work on that dispatcher, so a composition effect resumed
  from a worker runs (with the snapshot notifications) on the worker while layout runs on the AWT thread. Shown with a
  scratch probe (not committed): a `LaunchedEffect` receiving from a channel that an IO coroutine sends to ran on
  `DefaultDispatcher-worker-1/-3` with layout on `AWT-EventQueue-0` under v1, and both on `AWT-EventQueue-0` under v2.
  In the app the effect dispatcher is the Swing thread, so production code is not affected; nothing master-owned
  is at fault.
- **Fix:** the class uses `androidx.compose.ui.test.v2.runDesktopComposeUiTest` (same checks). **20 of 20** runs under
  load passed (10 tests each, fresh JVM, two busy loops), run in a clean worktree of `HEAD` because the main tree did
  not configure (another role's uncommitted `desktop/android-compat/build.gradle.kts`).
- **Same exposure elsewhere:** the other 46 UI test classes still use v1; any of them whose screen model resumes a
  composition from a worker can fail the same way, rarely. Proposal: move them to v2 one at a time with repeated runs,
  as a separate task.

## Breadth job reads the whole index (`5d7eaf656b`, Forge 16:58)

The job's own grep found 1,686 APKs; the packaged checker's `--index` finds all 1,701 at `37749703df` (checked locally
with `:desktop:extension-runtime:linkCheck --index=… --from=1695 --count=10`: `[1701/1701]`). It now downloads and
checks one APK at a time (the grep version downloaded 8 at once), so the job takes longer; its timeout is 90 minutes.
Progress goes to `breadth/progress.log` in the artifact.

## ANSWER 015 (master-owned files) and the Linux menu entry

- **`HttpPageLoader`:** `docs/kmp-desktop/android-fixes/httppageloader-race.patch` (README entry), made from local
  branch `fix/httppageloader-race` on `origin/master` `15610e67e4` in a temporary worktree: the file is
  byte-identical to `multiplatform`'s; new `HttpPageLoaderTest` (MockK chapter cache with one writer per key). Before
  the fix it failed (`Ready` with the image not cached), after it 5 of 5 passed; `spotlessApply`, `spotlessCheck`,
  `:app:compileDebugKotlin` passed there; `git am --3way` on a clean `origin/master` gives the same tree.
  UPSTREAM_AUDIT.md 7.2 lists it as a temporary difference.
- **`ChapterCache`:** `c3c4df0f7f`: `ChapterCacheReflection` is the only reflection into it (the teardown close and
  the reader race test's lock); `ChapterCacheReflectionTest` fails naming the field when master renames, removes or
  retypes it, and checks that the close really closes the disk cache. Note for Forge: the race test's use (holding the
  cache's lock) is test set-up, not teardown; it goes through the helper too.
- **Linux smoke (`d776182683`, Forge 16:47):** the workaround `fd0807e357` is gone; the job records the menu folders
  before the install and checks that `komikku-Komikku.desktop` is installed after it (in `/usr/share/applications`,
  where postinst copies it without menu folders, or `/usr/local/share/applications`, where `xdg-desktop-menu` puts it
  when that folder exists) and gone after the removal. Checked with `bash -n` only; the next CI run is the first real
  one.

## ANSWER 018 (the unsigned RPM)

- `4921032296`: the signing hook, off without the secret `RPM_SIGNING_KEY` (optional `RPM_SIGNING_KEY_PASSPHRASE`).
  The Linux `package` job's step `Sign RPM` runs `.github/scripts/desktop_rpm_sign.sh` after the packaged self-test:
  keyring in `$RUNNER_TEMP/komikku-rpm-gnupg` (deleted by the script and again by an `always()` step), `rpmsign
  --addsign`, then `rpm -K` against a temporary rpm database holding only that key. The public key becomes the asset
  `Komikku-<v>-linux-x64-rpm-signing-key.asc` (in the checksum file); without the secret the assets are unchanged.
  Local test with Homebrew's rpm 6.1: keys with and without a passphrase sign and verify, a wrong passphrase fails,
  the keyring is gone afterwards; a tampered copy, an unsigned package and a signed one without its key all fail
  `rpm -K`. The runner has rpm 4.18.2, whose sign command has `%{?_gpg_sign_cmd_extra_args}` (checked in its macros).
- `43ff4c5304`: the CI proof in the `smoke` job (non-blocking), after the unsigned path: rows "Signed with a throwaway
  key (desktop_rpm_sign.sh)", "Throwaway public key imported (rpm --import)", "Signed package verifies in Fedora
  (rpm -K)", "Tampered copy fails rpm -K", "Install the signed package (rpm -i, without --nosignature)", "Menu entry
  installed by the signed package", "Erase the signed package (rpm -e)". The key is generated on the runner with a
  random passphrase; the public key is kept as `logs/throwaway-public-key.asc`. Not yet run on a runner (no docker
  here; the section ran against a mocked container).
- Docs: BUILDING.md "Signing" (secrets table, the Linux paragraph, the `.deb` / future apt repository note), "What CI
  downloads and runs" (`rpmsign`, `gpg`), "Installing on Linux"; the release notes template
  `.github/scripts/desktop_release_notes.md` (the draft's notes, unsigned or signed RPM paragraph chosen by the key
  asset; pasted by hand into an existing release); new `TESTING_LINUX.md` (there was no Linux testing doc).

## macOS smoke job (design only, not built)

What the Linux / Windows smoke covers, for `Komikku-<v>-macos-arm64.dmg` on `macos-15` (arm64), non-blocking like them:

1. Checksums of the artifact; `hdiutil attach -nobrowse -readonly` the DMG, `ditto` the `.app` to a temporary
   `Applications` folder, `hdiutil detach`. While unsigned: `xattr -dr com.apple.quarantine` is not needed (CI files
   have no quarantine flag); record `codesign -dv` and `spctl -a -vv` output as INFO (rejected until signing exists;
   with signing, a PASS check).
2. Start `Komikku.app/Contents/MacOS/Komikku` with `JAVA_TOOL_OPTIONS=-Dkomikku.dataDir=<temp>` (never the default
   `~/Library/Application Support/Komikku`, checked untouched at the end). GitHub's macOS runners have a logged-in
   GUI session, so no virtual display is needed.
3. Window: find it with `osascript -e 'tell application "System Events" to get name of windows of process "Komikku"'`
   (needs Accessibility for the runner's shell; the hosted image grants it to `/bin/bash`, to be confirmed in the first
   run); screenshots with `screencapture -l <window id>` (window id from a tiny Swift/`CGWindowListCopyWindowInfo`
   helper or `GetWindowID`) or the whole screen with `screencapture -x`.
4. Shortcuts: Cmd+1…5 (macOS uses Cmd, `DesktopShortcuts`) through `osascript … keystroke "2" using command down`,
   the same screenshot comparison as Linux (`compare` from ImageMagick via Homebrew, preinstalled on the image).
5. Second start: minimize (`set miniaturized of window 1` via System Events), start the launcher again on the same data
   folder: exit code 0, window un-minimized, one window.
6. Quit with Cmd+Q (the app's quit handler, `DesktopAppEvents`): process ends, exit code 0; the log check with the same
   allow-list; no `hs_err_pid*.log`.
7. `--self-test-notify` once (osascript backend; exit 0 and the `OK … osascript exited with 0` line), INFO only, as
   macOS does not say whether a banner appeared.
8. Upload screenshots and logs like the others. Open questions for the first run: Accessibility permission on the
   hosted runner, and whether an unsigned app started from the shell gets a window in front.
