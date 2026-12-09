# Review: merge of `master` (`ef838f3420`, then `75966120e7`) into `multiplatform`

Status: Reviewer — done: review of `origin/multiplatform..merge/master-ef838f3420` (`215e94a5c6`), focus areas 1–5;
1 High, 3 Medium, 8 Low, 3 Info — left: the items under "Not covered" at the end.

Scope: our side of the merge (merge commits `cc52db5039`, `ba32f3da67` and the resolution commits on top), against
`origin/multiplatform` `45e0cb33e9` and `origin/master` `75966120e7`. `master`'s own commits were not reviewed. Gradle
use: one dry run (`spotlessCheck --dry-run`, configure-on-demand off) under the shared lock; nothing else was built.

## Summary

| # | Severity | Area | Finding |
|---|----------|------|---------|
| 1 | High | Build logic | `spotlessCheck` no longer reaches `:app-shared`, `:core:preference`, `:core:quickjs`, `:source-js` |
| 2 | Medium | Updater | Start-up check and scheduler catch-up both contact GitHub again (the throttle that prevented it is gone) |
| 3 | Medium | Catalog check | Version check is by key name only: a renamed or removed `master` key silently ends the check |
| 4 | Medium | CI | The two new checks cannot fail anything, run only on pull requests, and a failure skips compile and tests |
| 5 | Low | Hooks | `app/build.gradle.kts`: unmarked import (listed, but avoidable) |
| 6 | Low | Hooks | `presentation-core` drops `master`'s Compose plugin; ours copies a `configureCompose` that `master` no longer has |
| 7 | Low | Build logic | Hand-split `master` bundles in three scripts are not checked against `master`'s bundles |
| 8 | Low | Docs | Stale KDoc in `KmpLibrary.kt` / `KmpCompose.kt` (old plugin and catalog names) |
| 9 | Low | Docs | Desktop copies' "synced to `15610e67e4`" headers and UPSTREAM_AUDIT.md 7.1 were not moved |
| 10 | Low | Hooks | `MERGE_STATE.md` sits at the repository root |
| 11 | Low | Hooks | `exh/log/Logging.kt`: behaviour change in a `master` file, not on the hook list (pre-existing) |
| 12 | Low | Hooks | `.claude/settings.json`: tool permission file not on `master`, not on the hook list (pre-existing) |
| 13 | Info | Branch | Branch lacks `origin/multiplatform`'s two latest commits (ANSWER 030 itself, HANDOVER.md) |
| 14 | Info | Conflicts | The six conflicted `master`-owned Kotlin files and `HttpPageLoader.kt`: verified correct |
| 15 | Info | Refactor | Preference property refactor: verified purely mechanical; updater parity with Android otherwise holds |

## Findings

### 1. High — `spotlessCheck` no longer checks four of our modules

**Where:** `app-shared/build.gradle.kts:1-6`, `core/preference/build.gradle.kts:1-6`, `core/quickjs/build.gradle.kts`
(plugins block), `source-js/build.gradle.kts:27-31`; `gradle/build-logic-multiplatform/.../Plugins.kt:19-25`.

**What is wrong:** on `origin/multiplatform`, Spotless reached every module through `buildSrc`'s `mihon.library`
(`id("mihon.code.lint")`), which `mihon.library.kmp` and `:source-js` applied. `master`'s new build logic applies Spotless
only where a script lists `alias(mihonx.plugins.spotless)`; neither `master`'s `mihon.plugins.kotlin.multiplatform` nor
our `mihon.library.kmp` / `.compose` / `.helpers` applies it, and these four scripts do not list it. So `./gradlew
spotlessCheck` (the CI gate, and the gate in COORDINATION.md rule 3) silently skips `:app-shared` (the largest shared
module), `:core:preference`, `:core:quickjs` and `:source-js`.

**Evidence:** `spotlessCheck --dry-run -Dorg.gradle.configureondemand=false` lists 21 `spotlessCheck` tasks: `:app`,
`:build-logic`, `:core-metadata`, `:core:archive`, `:core:common`, `:data`, the three `:desktop:*`, `:desktopApp`,
`:domain`, `:flagkit`, the three `:i18n*`, `:presentation-core`, `:presentation-widget`, `:source-api`,
`:source-local`, root, `:telemetry`. None for the four modules. The gap already let a violation in:
`source-js/build.gradle.kts:50-51` has two consecutive blank lines (from `cd83127ff6`), which ktlint's
`no-consecutive-blank-lines` rejects.

**Suggested fix:** add `alias(mihonx.plugins.spotless)` to the plugins block of the four scripts (all ours, no hook
needed), then `spotlessApply` and review what it changes; or have `PluginKmpLibrary` apply `mihon.plugins.spotless`
(then only `:source-js` needs the alias). Add a line to BUILDING.md's gate list that every module must show a
`spotlessCheck` task.

### 2. Medium — start-up check and the scheduler's catch-up both contact GitHub again

**Where:** `desktopApp/.../updater/DesktopAppUpdateChecker.kt:69-90` and `:121-131`; `desktopApp/.../Main.kt:113-118`;
`desktopApp/.../scheduler/DesktopScheduler.kt:100-123` (`isDue` reads `task.lastRun()` at once).

**What is wrong:** `4d32b0b1df` removed `Check.Throttled`. That throttle was what stopped the second request when the
start-up check and the scheduler's first `checkNow()` overlap. `checkOnStart` only *launches* the check on
`Dispatchers.IO`; `scheduler.start()` runs right after and its `isDue` reads `lastAppUpdateCheck` before the start-up
check's network answer has written it. When the 3-day task is due at start (first launch, or any launch three or more
days after the last answer), the task is started, waits on the checker's mutex, and then contacts GitHub a second
time: nothing reuses a fresh *answer*, only a fresh *failure*. The comments at `Main.kt:113-114` ("does not ask GitHub a
second time") and the `checkOnStart` KDoc ("finds the task's last run already updated") now describe something the
code no longer guarantees. No test covers start-up plus scheduler (`DesktopAppUpdateCheckerTest` has none).

**Evidence:** before `4d32b0b1df`, `check()` returned `Throttled` when `lastAnswer` was within 2 days; now only
`lastFailure` is checked (lines 71-75). Android (`MainActivity.CheckForUpdates`) runs `AppUpdateJob.setupTask` and one
check per cold start; it does not run a second check right after.

**Suggested fix:** reuse a fresh answer like a fresh failure: in `check()`, when `!forceCheck` and
`lastAppUpdateCheck` is within `FAILURE_RETRY_DELAY` (10 minutes) of now, return the last result (keep the last
`Check` next to `lastFailure`) without contacting GitHub. Add a test: `lastRun = 0`, `checkOnStart`, then the scheduler's
`checkNow()` and `awaitRunning()`, expect `fake.requested.size == 1`.

### 3. Medium — the catalog check misses a renamed or removed `master` version key

**Where:** `gradle/build-logic-multiplatform/build.gradle.kts:40-70` (`masterVersions[alias] ?: return@mapNotNull null`
at line 60); `gradle/multiplatform.versions.toml:8-11`.

**What is wrong:** failure mode 1 (a repeated version that drifts from `master`) is checked by identical key name only.
If `master` renames or removes `android-gradle`, `kotlinx-coroutines`, `xmlutil` or `okhttp` (its catalog cleanup
`09569d23e8` renamed many keys), our key matches nothing and is skipped without a word, so the four "`= libs`" versions
can then drift with the check green: a false negative in exactly the case the check exists for. The "`# = libs <key>`"
comments state the intent but nothing reads them. Failure mode 2 (duplicate library) is sound: it compares
`group:name` against all three `master` catalogs. Neither mode looks at `[plugins]` or `[bundles]` (no overlap today).
I found no false positive: the keys compared are the four mirrored ones, all present in `libs` with equal values.

**Suggested fix:** make the mirrored keys explicit and required: parse the `# = libs <key>` annotation (or keep a
`val mirrored = mapOf("okhttp" to "libs" ...)` in the script) and fail when `master`'s catalog lacks that key ("`master`
renamed or removed `<key>`: update gradle/multiplatform.versions.toml"); also fail when a version of ours is unannotated
but has the same name as one of `master`'s. Prove it as before with a temporary rename.

### 4. Medium — the two new checks cannot fail anything, and a failure hides the desktop results

**Where:** `.github/workflows/build_desktop.yml:84-88` (`pr-check`, `continue-on-error: true`), `:118-127` (the two new
steps), `:129-134`.

**What is wrong:** ANSWER 030 asked for the catalog check "in `verifyBorrowedSources`' place in the gates and in CI".
It runs only in `pr-check`, which (a) is `continue-on-error`, so a drifted catalog or a formatting error in the build
logic never fails a pull request, (b) runs only on `pull_request`, so a merge of `master` pushed straight to
`multiplatform` is not checked at all, and (c) runs the two checks *before* "Compile desktop app" and "Run desktop tests"
without `if: ${{ !cancelled() }}` on those, so a formatting slip in the build logic skips the compile and the 650 tests
of that run. The reason for `continue-on-error` (the desktop port is experimental) does not apply to these two checks:
they are fast, deterministic and do not depend on the port's stability.

**Suggested fix:** move both steps into a small job of their own without `continue-on-error` (checkout, JDK, Gradle,
the two tasks), triggered on pull requests and on pushes to `multiplatform` touching `gradle/**`; or at least add
`if: ${{ !cancelled() }}` to the compile and test steps so their results still come.

### 5. Low — `app/build.gradle.kts`: an unmarked import

**Where:** `app/build.gradle.kts:1` (`import mihon.buildlogic.applyAppSourceBorrowing`).

**What is wrong:** the only line in a `master`-owned file outside `// KMK` markers. It is on UPSTREAM_AUDIT.md 7.2 ("and
its import"), and ktlint forbids comments inside the import list, so the integrator could not mark it. It still conflicts
with any `master` edit to the first imports and is easy to drop at a merge.

**Suggested fix:** avoid both the import and the call: a plugin `mihon.app.borrowing` (or let `mihon.library.kmp.helpers`
do it when applied to `:app`) whose `apply` calls `applyAppSourceBorrowing()`. `app`'s hook is then the one plugin line in
the existing `// KMK` block, and the separate `applyAppSourceBorrowing()` block at lines 31-34 goes away.

### 6. Low — `presentation-core` no longer follows `master`'s Compose plugin

**Where:** `presentation-core/build.gradle.kts:1-12`; `gradle/build-logic-multiplatform/.../KmpCompose.kt:40-79`;
`master`'s `gradle/build-logic/src/main/kotlin/PluginComposeAndroid.kt`.

**What is wrong:** the comment is accurate (master's plugin adds the BOM and `ui-tooling-preview` to the top-level
configurations, which `mihon.library.kmp` mirrors to desktop) and the block is marked and listed. The consequences are
not written down: (a) whatever `master` later adds to its Compose plugin (compiler options, stability configuration) does
not reach `presentation-core`; (b) `ui-tooling-preview` changes from `api` (master) to `androidMain` `implementation`, so
consumers no longer get it transitively (today `app` and `presentation-widget` apply the plugin themselves, so nothing
breaks); (c) `configureKmpCompose` copies the metrics / reports options of the old `configureCompose` ("as in
`configureCompose`", line 38), which `master`'s rewritten `PluginComposeAndroid` no longer has: a copied body, which
ANSWER 030 asked to avoid, and already out of step.

**Suggested fix:** add (a) and (b) to the `presentation-core` entry of UPSTREAM_AUDIT.md 7.2 with "at each merge: diff
`PluginComposeAndroid.kt` and port to `configureKmpCompose`"; drop the metrics / reports block from `configureKmpCompose`
unless something uses it.

### 7. Low — hand-split `master` bundles are not checked

**Where:** `core-metadata/build.gradle.kts:42-48`, `domain/build.gradle.kts:48-59`, `source-local/build.gradle.kts:62-67`.

**What is wrong:** these list the members of `master`'s `libs.bundles.serialization` and `libs.bundles.kotlinx.coroutines`
by hand (minus the Android-only member). They match `master`'s bundles today (checked), but if `master` adds a member,
our modules silently miss it on both targets, and `checkMultiplatformCatalog` does not look at bundles.

**Suggested fix:** extend the catalog check with the expected member lists of these two bundles (fail with "master's
bundle `serialization` changed: update the split in core-metadata, domain, source-local").

### 8. Low — stale KDoc in our build logic

**Where:** `KmpLibrary.kt:18-22` ("applied ... on top of `mihon.library` + `kotlin("multiplatform")`", "Targets:
`androidTarget()` + ..." — `master`'s plugin now adds the Android target); `KmpCompose.kt:17` (the `compose` catalog and
`compose.material3.core`, gone), `:26` (`libs.compose.multiplatform.*`, `libs.bundles.compose.multiplatform`, now
`kmp.*`), `:38` (`configureCompose`, gone with `buildSrc`).

**Suggested fix:** update the names (`master`'s `mihon.plugins.kotlin.multiplatform`, `libs.androidx.compose.*`,
`kmp.compose.multiplatform.*`, `kmp.bundles.compose.multiplatform`).

### 9. Low — desktop copies' "synced to" headers were not moved

**Where:** UPSTREAM_AUDIT.md 7.1 table (lines 363-368); headers in `LibraryActions.kt:32`, `LibraryFilterSort.kt:66`,
`SourceFilterItems.kt:19`, `CloudflareChallenge.kt:11`.

**What is wrong:** INSTRUCTION 027 asks to re-sync the 7.1 copies and update their headers. Since `15610e67e4`, `master`
changed only `LibraryScreenModel.kt`, and only by the property refactor (`c8aa208df1`, `a882e032ec`); the other followed
files are unchanged. So nothing needed porting, but the headers still say `15610e67e4`, and the next merge's
`git diff <synced>..origin/master` will show the whole refactor again as if it were unported.

**Suggested fix:** move the four headers and the table to `75966120e7` with a note "property refactor only".

### 10. Low — `MERGE_STATE.md` at the repository root

**Where:** `MERGE_STATE.md` (new, root).

**What is wrong:** not a multiplatform-owned path, so it is a new difference from `master` that is on no list; it also
reads as a working note, and a later merge of `master` would carry it forever.

**Suggested fix:** move it to `docs/kmp-desktop/` (e.g. `MERGE_EF838_STATE.md`) or fold it into PROGRESS.md before the
pull request.

### 11. Low — `exh/log/Logging.kt`: behaviour change in a `master` file, not on the hook list (pre-existing)

**Where:** `core/common/src/main/kotlin/exh/log/Logging.kt:8-23, 37, 45` (from `5a055cba6e`, `be9ef50240`, both before
this merge).

**What is wrong:** a companion object's log lines are now tagged with the enclosing class. Inside KMK markers, but it is
behaviour on Android too, not a declaration-level hook (ANSWER 014), and it is not on UPSTREAM_AUDIT.md 7.2 or 7.3.

**Suggested fix:** list it in 7.2 with its reason, or send it to `master` as a fix and keep the file byte-identical.

### 12. Low — `.claude/settings.json` not on `master` and not listed (pre-existing)

**Where:** `.claude/settings.json` (added by `85232d7822`).

**What is wrong:** a tool permission file (allows `gh api` calls on one issue's comments) that `master` does not have,
outside every multiplatform-owned path, and on no list. It is session tooling, not project configuration.

**Suggested fix:** remove it from the branch, or list it in 7.2 if the team needs it there.

### 13. Info — the branch is not on top of `origin/multiplatform`

`merge/master-ef838f3420` starts at `7627795c10`; `origin/multiplatform` has since gained `d094f77211` (ANSWER 030 in
ATLAS_INSTRUCTIONS.md) and `45e0cb33e9` (HANDOVER.md). The branch's docs cite ANSWER 030, but its ATLAS_INSTRUCTIONS.md
stops at INSTRUCTION 029. `git merge-tree` of `HEAD` with `origin/multiplatform`: no conflicts. Merge
`origin/multiplatform` into the branch (or let the pull request do it) before landing.

### 14. Info — conflict resolutions verified

- **Six `master`-owned Kotlin files** (`SourcePreferences`, `MigrateSourceScreen`, `SecureActivityDelegate`,
  `FeedScreenModel`, `MigrateSourceScreenModel`, `MigrationConfigScreen`): `master` touched them since the merge base
  only with `c8aa208df1` / `a882e032ec` (`git log 15610e67e4..origin/master`). For each, our difference from `master`
  now equals our difference from the merge base on `origin/multiplatform` line for line, except `name()` → `name`
  (`MigrateSourceScreen.kt`: identical). No Komikku behaviour lost; every hook keeps its `// KMK` markers (nested in
  `// SY` blocks where it was). `SourcePreferences`' default equals `LocaleHelper.getDefaultEnabledLanguages()`, which
  `master` did not change. The same holds for `FeedItems.kt` and `MigrationConfigScreenModel.kt` (ours).
- **`HttpPageLoader.kt`** is byte-identical to `master`.
- **`master`'s build logic, catalogs, root `build.gradle.kts`, `gradle.properties`, wrapper, `.editorconfig`,
  `build_pull_request.yml`, `build_push.yml`:** byte-identical to `master`.
- **Item 1 list:** every `master`-owned file that differs from `master` already differed before the merge (same file
  set as `15610e67e4..origin/multiplatform`, minus `HttpPageLoader.kt` and the three deleted catalogs, plus
  `MERGE_STATE.md`). Those whose difference changed in this merge: `AGENTS.md` (one paragraph, as INSTRUCTION 029
  says), `settings.gradle.kts`, the module scripts of `app`, `core-metadata`, `core/archive`, `core/common`, `data`,
  `domain`, `presentation-core`, `source-api`, `source-local` (all inside `// KMK`, all on 7.2, apart from finding 5),
  the six Kotlin files above, `MERGE_STATE.md` (finding 10). `i18n*` scripts: `jvm("desktop")` in `// KMK`, listed.
  Pre-existing, unlisted: findings 11 and 12.

### 15. Info — refactor and updater parity verified

- **Preference properties** (`2ac5e4c11b`, `f4af1d5e9d`, `05c68acce1`): with every `()` removed from both sides, the
  removed and added lines of each file are identical, so no call changed meaning (no `changes()` became a `get()` or
  the reverse, no preference swapped). `92ff361b4a` is covered by item 14. Our own preference classes that keep
  functions (`DesktopSchedulerPreferences.lastAppUpdateCheck()`, `ExhPreferences.logLevel(debug)`) are unchanged, as
  they should be.
- **Updater:** Android pushes `NewUpdateScreen` at every cold start that finds an update (`MainActivity.CheckForUpdates`),
  so the desktop dialog at every start is parity, not a regression. One version at a time comes from the shared
  `GetApplicationRelease`. `master`'s `39995a4c3f` / `82d21b542f` concern the Android APK download, which the desktop
  does not have. Apart from finding 2, nothing regressed.
- **One hierarchy:** `addJvmSharedGroup()` adds `jvmShared{Main,Test}` with `dependsOn` `common*` and makes
  `androidMain` / `androidUnitTest` and `desktopMain` / `desktopTest` depend on it, on top of the template `master`'s
  plugin applies explicitly (so the extra edges do not trigger the "template not applied" warning). The template's
  direct `android* → common*` edges stay, which is redundant but valid. `androidInstrumentedTest` is rightly left out.
  If `master` moves to the new Android KMP library plugin (`androidHostTest`), `getByName("androidUnitTest")` fails
  loudly, which is the right failure.

## Not covered

- Whether the desktop `HttpPageLoaderRaceTest` still fails without `master`'s per-page lock (DECISION 028: "keep our
  test only if it still tests something"); and the INSTRUCTION 027 desktop check that Retry after a decode failure
  fetches the page again (MERGE_STATE.md lists it as not run).
- A line-by-line audit of the roughly 60 pre-existing `master`-owned differences against 7.2 / 7.3 (only the ones
  this merge changed, plus spot checks, were compared).
- Whether the files `master` added since `15610e67e4` and that borrowed `app` files now use are all on the borrowing
  list (the integrator's `:app:verifyBorrowedSources` passed; not re-checked).
- The iOS compile of `:source-js`, a packaged-app run, and any build or test run beyond the one dry run.

## Response

Integrator, on `merge/master-ef838f3420` after merging `origin/multiplatform` (`364de511e6`, no conflicts).

| # | Status | Commit | Notes |
|---|--------|--------|-------|
| 1 | Fixed | `a579953b53` | `alias(mihonx.plugins.spotless)` in the four scripts (all ours; `master`'s scripts and plugins untouched). The dry run (configure-on-demand off) now lists 25 `spotlessCheck` tasks, including `:app-shared`, `:core:preference`, `:core:quickjs`, `:source-js`. The one violation was `source-js/build.gradle.kts`'s double blank line. BUILDING.md: every module must show the task. |
| 2 | Fixed | `9c95e344b6` | An automatic check reuses any result of this process from the last `FAILURE_RETRY_DELAY` (answer or failure), so whichever of the start-up check and the catch-up gets the answer first, the other does not ask. New test (start-up request held open while the catch-up starts): 2 requests before, 1 after. The "not throttled" test now checks a reuse right after and a new request 10 minutes later. Comments in `Main.kt` and `checkOnStart` changed to match. |
| 3 | Fixed | `5c14ec08be` | The check reads the `# = <catalog> <key>` marks: the marked key must exist in that `master` catalog with the same value ("master renamed or removed": names our key, `master`'s key and file, and the file to edit), and a version named like one of `master`'s must carry a mark. Proved with a temporary edit (a mark pointing to a missing key, a mark removed): both reported, reverted, green. |
| 4 | Fixed | `6440326ca4` | Both checks moved out of `pr-check` (its `continue-on-error` unchanged) into `.github/workflows/build_logic_check.yml`, without `continue-on-error`, on pull requests into `multiplatform` and pushes to it touching `gradle/**`, `settings.gradle.kts`, `.editorconfig`. A workflow of its own rather than a job of `build_desktop.yml`: that workflow's push trigger only fires on its marker file, and widening it would also start the packaging and Windows jobs on every such push. The desktop compile and tests no longer depend on the checks. |
| 5 | Open (listed) | `c30f256142` | The plugin that would remove the import was not done (needs `app`'s hook to change; not quick). The 7.2 entry now says why the import is unmarked and what to do at a merge. |
| 6 | Open | | Not in this round. The KDoc now says `master`'s `PluginComposeAndroid` no longer has the metrics / reports options (`d5aa7a7da8`); dropping them and documenting (a) / (b) in 7.2 is left. |
| 7 | Open (listed) | `c30f256142` | Listed in 7.2 with the check to do at each merge; extending the catalog check to bundles is left. |
| 8 | Fixed | `d5aa7a7da8` | `master`'s plugin and catalog names in `KmpLibrary.kt` / `KmpCompose.kt`. |
| 9 | Fixed | `9d26085505` | Four headers, the two tests' KDoc and the 7.1 table moved to `75966120e7` with "property refactor only" (checked: only `c8aa208df1` / `a882e032ec` touched the followed files). |
| 10 | Fixed | | Moved to `docs/kmp-desktop/MERGE_STATE_EF838.md` right after the merge landed on `multiplatform` (the landed tree stayed the reviewed one). |
| 11 | Open (listed) | `c30f256142` | On 7.2 with its reason (INSTRUCTION 021); sending it to `master` is left. |
| 12 | Open (listed) | `c30f256142` | On 7.2 as session tooling to remove before the port goes to `master`. |
| 13 | Fixed | `364de511e6` | `origin/multiplatform` (`45e0cb33e9`) merged. |
| 14, 15 | Info | | Nothing to do. "Not covered" items unchanged. |

Gates after these commits (one run, configure-on-demand off): `spotlessCheck` (now 25 tasks),
`:build-logic-multiplatform:spotlessCheck`, `:build-logic-multiplatform:checkMultiplatformCatalog`, `:desktopApp:test`
(651 tests, 0 failed): all green. Not re-run: `:app:compileDebugKotlin`, `:app:testReleaseUnitTest`,
`:app:verifyBorrowedSources` (no Android source or borrowing list changed since their last green run).

## Re-review

Reviewer, on the fixes `364de511e6`..`93fd4b8def` only. Runs (shared Gradle lock, this worktree, tree clean after
each): the new updater test with `9c95e344b6`'s production change reverted, then with it restored; the four modules'
`spotlessCheck`; `checkMultiplatformCatalog` on the current catalogs and on a temporary edit (reverted).

| # | Verdict | Notes |
|---|---------|-------|
| 1 | Approved | `a579953b53` adds `alias(mihonx.plugins.spotless)` to `app-shared`, `core/preference`, `core/quickjs`, `source-js` only (all ours) and removes the double blank line. No `master`-owned script or plugin changed in `b692a4bfd4..HEAD`. `:app-shared`, `:core:preference`, `:core:quickjs`, `:source-js` `spotlessCheck`: green. In CI they are gated by `build_pull_request.yml`'s `spotlessCheck`, which runs on every pull request (no branch filter). |
| 2 | Approved | `9c95e344b6`: an automatic check reuses the last result of this process for 10 minutes. A manual check (About, `forceCheck = true`) never reuses, so it cannot be hidden; the scheduled task runs every 3 days, so only the start-up / catch-up pair falls in the window. A reused result does not republish `available`, so a dismissed dialog does not come back. Failure reuse is as long as before (10 minutes). New test `the scheduler's catch-up while the start-up check waits for GitHub does not ask it again`: with the production change reverted it fails (`expected:<1> but was:<2>`), restored it passes. |
| 3 | Approved | `5c14ec08be`: with a temporary edit (`# = libs xmlutil-gone`, and the mark removed from `okhttp`) one run reported both: "mirrors "xmlutil-gone" ... which master renamed or removed" and "has the name of a version in master's ... but no "# = libs okhttp" mark". Reverted. On the current catalogs the check is green (no false positive). |
| 4 | Approved, one Low (R2) | `build_logic_check.yml`: pull requests into `multiplatform` and pushes to it; `contents: read` only; the same pinned checkout / setup-java / setup-gradle SHAs and the same JDK set-up (`.github/.java-version`, temurin, `verify-signature`) as `build_desktop.yml`'s `pr-check`; no `continue-on-error`; the catalog step runs after a formatting failure. Paths: `gradle/**` covers `gradle/*.versions.toml`, both build logics and the wrapper; `settings.gradle.kts` is in. The four module scripts need not be: neither check reads them, and their formatting is `build_pull_request.yml`'s. The steps removed from `pr-check` leave its compile and tests unconditional. |
| 5, 7, 11, 12 | Accepted as recorded | Listed in UPSTREAM_AUDIT.md 7.2 with reason and what to do at a merge (`c30f256142`); one wording issue in 12's entry (R1). |
| 8 | Approved | `d5aa7a7da8`: `master`'s plugin and catalog names in `KmpLibrary.kt` / `KmpCompose.kt`. |
| 9 | Approved | `9d26085505`: no `15610e67e4` left in the four headers or the two tests' KDoc; 7.1 table at `75966120e7`. |
| 6, 10 | Open | As the Response says; not re-reviewed. |
| 13 | Approved | `364de511e6` merged `origin/multiplatform` (ANSWER 030 and HANDOVER.md now on the branch). |

### New findings

**R1. Low — an assistant product name in UPSTREAM_AUDIT.md.** `docs/kmp-desktop/UPSTREAM_AUDIT.md:440` describes
`.claude/settings.json` as "Claude Code tool permissions for the agents working on this branch". The team rules forbid
assistant or model names in files. Suggested fix: "a tool permission file for the agents working on this branch".

**R2. Low — `build_logic_check.yml` misses two inputs of its own run.** `.github/workflows/build_logic_check.yml:12-16`
and `:21-25`: a change to the root `gradle.properties` (JVM arguments, configure-on-demand; read by every Gradle run,
including these two tasks) or to `.github/.java-version` (the JDK of the run) does not start the workflow. Suggested
fix: add both paths to the two `paths` lists.

**R3. Info — the constant's name no longer says what it does.** `desktopApp/.../DesktopAppUpdateChecker.kt:135`:
`FAILURE_RETRY_DELAY` now also bounds the reuse of answers (its KDoc says so). A rename (e.g. `RESULT_REUSE_WINDOW`,
keeping the scheduler's retry delay separate or aliased) would read better; no behaviour change.

**Verdict:** the High and the three Mediums are fixed and approved; R1 and R2 are small follow-ups that need not block
the pull request.

### Forge on the re-review

- R1 fixed in `273fcd3ba0`, R2 fixed in `4627859dc5`. R3 (rename `FAILURE_RETRY_DELAY`) left as optional.
