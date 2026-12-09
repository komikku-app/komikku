# Review: third merge of `master` (`fe08057440`, the toolchain update) into `multiplatform`

Status: Reviewer — done: review of `0a913a617c..9275052384` on `merge/master-fe08057440`, focus areas 1–5 (0 High,
1 Medium, 4 Low, 6 Info), and of `9275052384..52b2e91615` in "Second part" (0 High, 0 Medium, 3 Low, 4 Info) — left:
the items under "Not covered" that "Second part" does not answer.

Scope: the merge commit `0a913a617c` and our ten commits after it up to `9275052384` (build logic on the Android KMP
library plugin, `verifyBorrowedSources`, unit-test aliases, catalog check, Compose Multiplatform 1.13.0 / Skiko 0.156.1,
the desktop deadlock test), against `master` `fe08057440`. The Upstream integrator's later commits (`67f8f69850` and
after) were not reviewed. Gradle use, two targeted runs through the lock wrapper:
1. `:data:desktopTest --tests tachiyomi.data.DesktopDatabaseTransactionsTest :core:quickjs:dependencies
   :source-js:dependencies --continue`, with a temporary mutation (finding 10);
2. `:domain:testDebugUnitTest --tests … --dry-run` (finding 2).

Both ran on the worktree as it was, with the Upstream integrator's uncommitted edits in it.

## Summary

| # | Severity | Area | Finding |
|---|----------|------|---------|
| 1 | Medium | Android host tests | The quickjs-kt Android-AAR exclusion no longer applies (`androidHostTestRuntimeClasspath`); host tests pass only by classpath order |
| 2 | Low | Unit-test aliases | `testDebugUnitTest` / `testReleaseUnitTest` are plain tasks now: `--tests` is rejected |
| 3 | Low | Android inputs | `src/test/resources` no longer reaches the Android host tests (latent: none exists today) |
| 4 | Low | Skiko | Nothing ties `skiko-awt` to the Skiko Compose Multiplatform brings; a mismatch shows only as `NoSuchMethodError` at run time |
| 5 | Low | Docs | Stale 1.12.2 / Skiko 0.150.2 statements and a stale KDoc line on `debug*` / `release*` configurations |
| 6 | Info | Android side | Manifest, res, R class, consumer rules, SDKs, desugaring, namespaces and host-test discovery: verified as before |
| 7 | Info | `android` extension | The project-extension trick: acceptable and safer than six hooks; what breaks when `master` changes |
| 8 | Info | `debugImplementation` | Open question 3: an unattached bucket is acceptable; do not move it to `androidMain` |
| 9 | Info | Hooks | `master`-owned files: same 53 differing files, same differences; the merge tree is the automatic merge; 7.2 matches |
| 10 | Info | Deadlock test | Fails without the fix (12 of 300 transactions after 30 s); the "foreign DesktopDatabase edit" in MERGE_STATE_FE08.md was this mutation |
| 11 | Info | Desktop / iOS / CMP | One hierarchy, nothing compiled twice, iOS only `:source-js`; CMP 1.13.0 / material3 1.13.0 match the BOM 2026.12.00 |

## Findings

### 1. Medium — the quickjs-kt Android-AAR exclusion no longer applies

**Where:** `gradle/build-logic-multiplatform/src/main/kotlin/mihon/buildlogic/QuickJsKt.kt:10-15`;
`core/quickjs/build.gradle.kts:33-34`; `source-js/build.gradle.kts:109-110`.

**What is wrong:** `useQuickJsKtJvmInAndroidHostTests` excludes `io.github.dokar3:quickjs-kt-android` only from
configurations whose name ends in `UnitTestRuntimeClasspath` (`com.android.library`'s `debugUnitTestRuntimeClasspath` /
`releaseUnitTestRuntimeClasspath`). The Android KMP library plugin's host tests resolve `androidHostTestRuntimeClasspath`,
which that pattern does not match. Run 1's dependency reports show both artifacts in that configuration for `:core:quickjs`
and for `:source-js`:
`io.github.dokar3:quickjs-kt-jvm:1.0.15` and `io.github.dokar3:quickjs-kt:1.0.15 → quickjs-kt-android:1.0.15`.
Both ship the same `com.dokar.quickjs` classes; the AAR has no host natives. The host tests (`core:quickjs` 38,
`source-js` 105) pass because the JVM jar comes first on the classpath, which is a dependency-order accident and not
what the build files say. Both build files' comments and the helper's KDoc ("swap quickjs-kt's Android AAR ... for the
JVM artifact") describe a swap that no longer happens.

**Suggested fix:** match the new name too (`it.name.endsWith("UnitTestRuntimeClasspath") || it.name ==
"androidHostTestRuntimeClasspath"`, or `endsWith("HostTestRuntimeClasspath")`), and update the KDoc. Then guard it,
for example with a small task (or a check in `verifyBorrowedSources`' style) that fails when
`androidHostTestRuntimeClasspath` of `:core:quickjs` / `:source-js` contains `quickjs-kt-android`, so the next plugin
rename cannot silently undo it again.

### 2. Low — the unit-test aliases do not take `--tests`

**Where:** `KmpLibrary.kt` `addUnitTestTaskAliases()`; `AGENTS.md:211` (`master`'s): "Single class:
`./gradlew :domain:testDebugUnitTest --tests "*.ClassName"`".

**What is wrong:** the aliases are plain tasks that depend on `testAndroidHostTest`, so a `Test` option on them fails.
Run 2: `:domain:testDebugUnitTest --tests "*GetApplicationRelease*" --dry-run` → "Problem configuring task
:domain:testDebugUnitTest from command line. > Unknown command-line option '--tests'." On this branch the AGENTS.md
recipe fails for every `mihon.library.kmp` module. The aliases are right for the root `testDebugUnitTest` /
`testReleaseUnitTest`. The problem is only single-test runs.

**Suggested fix:** say in BUILDING.md (and in the aliases' description) that a filtered run uses `testAndroidHostTest
--tests …`. Making the aliases real `Test` tasks would duplicate the test task's configuration and is not worth it.

### 3. Low — `src/test/resources` no longer reaches the Android host tests

**Where:** `KmpLibrary.kt` `addAndroidInputsFromSrcMain()` and the `configureEach` block (`desktopTest` resources only).

**What is wrong:** the old setup added `src/test/resources` to the Android `test` source set (`resources.srcDir(...)`);
the new one adds it to `desktopTest` only. No module has `src/test/resources` today (checked), so nothing breaks now.
But a test that reads a resource added there later would pass on desktop and fail on the Android host, or be skipped
there if guarded.

**Suggested fix:** add it to the host-test component as well (`onVariants { variant -> variant.hostTests.values.forEach
{ it.sources.resources?.addStaticSourceDirectory(...) } }`, or the plugin's equivalent), or fail the configuration when
`src/test/resources` exists, so the gap is found when it matters.

### 4. Low — the Skiko pin is not tied to Compose Multiplatform

**Where:** `gradle/multiplatform.versions.toml` (`skiko-awt`, "bump with it");
`gradle/build-logic-multiplatform/build.gradle.kts` (`checkMultiplatformCatalog`).

**What is wrong:** `:desktop:android-compat` compiles against `skiko-awt` from our catalog, but the app runs with the
Skiko that Compose Multiplatform's runtime brings (Gradle resolves the conflict to the newer one). With 1.13.0 and the
old 0.150.2 pin, everything compiled and 5 desktop tests failed with `NoSuchMethodError` at `DesktopFonts.kt:71`
(MERGE_STATE_FE08.md). That is code compiled against one Skiko API and run against another, not "two Skikos on the
classpath". The only guard is a comment. A screen the tests do not reach (fonts, Canvas paths in reader pages) would
fail only for users.

**Suggested fix:** let `checkMultiplatformCatalog` compare the `skiko-awt` version with the Skiko version that
`compose-multiplatform`'s `ui-desktop` module declares, or resolve `:desktop:android-compat`'s compile classpath with
`failOnVersionConflict` for `org.jetbrains.skiko` in a test configuration that also has the Compose runtime.

### 5. Low — stale version statements in docs and comments

**Where and what:**
- `docs/kmp-desktop/BUILDING.md:412` and `docs/kmp-desktop/CI_TEST_RELEASE.md:219`: what "the Compose plugin 1.12.2
  code" `MacSigner` does. The plugin is 1.13.0 now; re-check it or name the version that was read.
- `docs/kmp-desktop/UI_SMOKE_DESIGN.md:65`: `SkiaLayer.screenshot()` "(Skiko 0.150.2, public, `javap`-checked)". It
  still compiles, but the note names the old version.
- `docs/kmp-desktop/PLAN.md:132`: "currently CMP 1.12.2 for Kotlin 2.4.20".
- `KmpCompose.kt:21`: the example `org.jetbrains.compose.ui:ui:1.12.2` → androidx `ui:1.12.1` "while the BOM pins
  1.11.4"; the BOM 2026.12.00 now pins `ui` 1.13.1 and `material3` 1.5.0 (its POM in the Gradle cache).
- `KmpLibrary.kt:51`: "`debug*` / `release*` configurations stay Android-only". `debugImplementation` is now an
  unattached bucket (finding 8), and no `release*` configuration exists any more, so a `master` script line using one
  would fail.

(The catalog comment that still called 1.13.0 an "option" at `9275052384` was corrected after the range, in
`242f5d80d0`.)

**Suggested fix:** update each, or date them ("as read in 1.12.2").

### 6. Info — the Android side builds what it built before

Compared with the old `KmpLibrary.kt` (at `0a913a617c`) and `master`'s `PluginAndroidBase` / `configureAndroid`:
- **SDKs and desugaring:** `minSdk`, `compileSdk` and `enableCoreLibraryDesugaring` + `coreLibraryDesugaring` now come
  from `master`'s `PluginKotlinMultiplatform`, the same values `master`'s Android libraries get. `ndkVersion` is not
  set; none of these modules builds native code (prebuilt AAR natives need no NDK in a library).
- **Manifests:** every `src/main/AndroidManifest.xml` (and `src/androidMain` one) is an empty `<manifest />`, so the
  variant-API `addStaticManifestFile` changes nothing beyond keeping the path.
- **res / R:** only `presentation-core` has `src/main/res` (colors in `values`, `values-night`). Its generated
  `R.txt` has 795 entries, all `color`: its own resources only, as `android.nonTransitiveRClass` (now `master`'s
  default) wants. `app` imports `tachiyomi.presentation.core.R` (`NotificationExtensions.kt`); `:app:compileDebugKotlin`
  links the app's resources against it (MERGE_STATE gates). Other modules get no R class (Android resources off),
  and nothing references one.
- **assets / Java resources:** no module has `src/main/assets` or `src/main/resources`.
- **Consumer keep rules:** only `source-api` (`master`'s own `optimization.consumerKeepRules`) and `app-shared` (empty
  `consumer-rules.pro`, moved to the same DSL). The six swapped modules never declared any.
- **Namespaces:** unchanged (scripts' `android { namespace }`, finding 7).
- **Host tests:** `withHostTest {}` for exactly the modules with `src/test` or `src/commonTest` (`core/common`,
  `core/quickjs`, `domain`; `source-js` in its own script). That is the set that had Android unit tests before.
  `source-js` runs 105 on the Android host, the same as after I4. The root `testDebugUnitTest` / `testReleaseUnitTest`
  still reach them through the aliases. This branch's CI does not run Android tests at all, so this matters for the
  local gates only.
- Not verified by anyone: a release (R8) build of the app on this branch.

### 7. Info — the `android` project-extension trick (open question 1)

How it works: `exposeAndroidTargetAsProjectExtension` registers the KMP Android target as the extension `android`
when none exists. The six swapped `master` scripts keep `android { namespace = … }` byte-identical. Inside
`kotlin { android {} }` and at top level, both names reach the same target object.

What breaks if `master` changes:
- `master` adds to one of the six scripts' `android {}` something the target type lacks (`defaultConfig`,
  `buildFeatures`, `compileOptions`, `testOptions`, `lint`, `packaging`): the script fails to compile, with an
  unresolved reference, at configuration time, so it is found at the merge. A hook would have conflicted at the same
  merge, equally visibly.
- `master` (or AGP) registers its own `android` extension: ours is skipped silently, and the scripts configure
  `master`'s object. That is fine as long as it has `namespace`; otherwise it fails as above.
- A third-party plugin that looks up `android` by name and casts it to `CommonExtension` would quietly see none. The
  plugins on these six modules (SQLDelight in `data`, the Compose compiler, serialization, Spotless) do not depend on
  it: `data`'s Android compile and the app's link pass.
- Not checked: Android Studio / IDE sync with this extension.

Verdict: acceptable, and better than six `// KMK` hooks. The scripts stay byte-identical, and every failure found is
loud. One cheap hardening: when `findByName("android")` is not null and not the target, log or fail instead of
skipping silently, so a change in `master`'s plugin shows up at configuration time rather than as a confusing script
error.

### 8. Info — `debugImplementation` (open question 3)

Before, `presentation-core`'s `debugImplementation(libs.androidx.compose.uiTooling)` was in its debug variant and
reached the app's debug runtime. The app also declares it itself (`app/build.gradle.kts:226`), so the app's debug build
is unchanged. What is lost is ui-tooling on `presentation-core`'s own classpath, which only Android Studio previews
inside that module use. Keeping the unattached bucket is the right choice. Moving it to `androidMain` `runtimeOnly`
would ship ui-tooling in release builds.

### 9. Info — `master`-owned files and 7.2

- `git merge-tree --write-tree 77085892bd fe08057440` gives tree `af7e32836697…`, the tree of `0a913a617c`: the merge
  commit is the automatic merge, no resolution edits.
- No commit in the range touches a `master`-owned file.
- `git diff --diff-filter=M a4e8a62831 77085892bd` and `fe08057440 9275052384` list the same 53 files, and each file's
  changed lines are identical before and after. That includes the nine `master` changed in this range (`domain`,
  `source-api`, `source-local`, the three `i18n*` scripts, `app/build.gradle.kts`, `SearchScreenModel.kt`, `AGENTS.md`),
  where `master`'s new lines merged around our unchanged hooks.
- UPSTREAM_AUDIT.md 7.2's reworded reason (AGP 9's built-in Kotlin in `com.android.library`; the project-level
  `android`, top-level configurations and `src/main` inputs now coming from our plugin) matches the code.
- `gradle.properties` and root `build.gradle.kts` are byte-identical to `master`'s.

### 10. Info — the deadlock test fails without the fix

Mutation (run 1, then reverted from a saved copy): `DesktopDatabase.createHandler` passed `queryDispatcher` as
`AndroidDatabaseHandler`'s `transactionDispatcher` too, which is the behaviour before `01ef70abfd`. Result:
`DesktopDatabaseTransactionsTest` failed at line 44, `expected:<300> but was:<12>`, after the 30 s timeout. With the
fix it passes (MERGE_STATE gates). So the test pins the fix the desktop inherits from `master`'s handler.

MERGE_STATE_FE08.md ("Left", `52b2e91615`) records "an uncommitted edit of `DesktopDatabase.kt` (a separate transaction
dispatcher passed …) appeared … and was gone again". That was this mutation, made by the Reviewer from 01:08 to
about 01:09 and reverted byte for byte. It passed the *same* dispatcher, not a separate one; the note can say so.

### 11. Info — desktop, iOS and the Compose Multiplatform move

- **One hierarchy:** `addJvmSharedGroup` hangs `androidHostTest` under `jvmSharedTest` lazily (it exists only after
  `withHostTest`). `androidMain` / `androidHostTest` drop the shared dirs, so nothing is compiled twice; a second
  compile would have failed with redeclarations. `domain` runs 122 tests on both the host and the desktop.
- **iOS:** only `:source-js` has iOS targets; its Android target moved to `kotlin { android {} }` and nothing else
  changed for iOS (Gradle part green, MERGE_STATE).
- **CMP 1.13.0:** `compose-multiplatform` 1.13.0, `compose-multiplatform-material3` 1.13.0 and `skiko-awt` 0.156.1
  are consistent. The BOM 2026.12.00 POM pins androidx `material3` 1.5.0 and `ui` 1.13.1, matching the JetBrains builds
  the desktop uses. No workflow or script pins the old CMP or Skiko version; the stale mentions are in finding 5.
- `master` calls `withHostTest {}` in `source-api` and `source-local` "until KT-83319 is resolved", modules without
  tests. Our test-less `mihon.library.kmp` modules (`core-metadata`, `core/archive`, `data`, `presentation-core`,
  `app-shared`) do not. All gates pass, so whatever KT-83319 is about does not hit the Gradle build here; it may be an
  IDE issue.

## Not covered

- The Upstream integrator's commits after `9275052384` (`67f8f69850` desktop copies and tracker login fields,
  `ce90b84281`, `242f5d80d0`, `52b2e91615`) and INSTRUCTION 033 points 3 and 5 (desktop copies, `preview` → `nightly`).
- The packaged-app `--self-test` / `--ui-smoke` on 1.13.0 and the iOS WebKit simulator step.
- A release / R8 build of the Android app, and Android Studio sync with the `android` extension trick.
- Runtime behaviour changes of Compose Multiplatform 1.13.0 beyond what the desktop tests cover.
- What KT-83319 is (finding 11).

## Second part (9275052384..52b2e91615)

Scope: the Upstream integrator's `67f8f69850` (desktop tracker credentials dialog on `TextFieldState` /
`OutlinedSecureTextField`; copy headers and UPSTREAM_AUDIT.md 7.1 rows moved to `fe08057440`), `ce90b84281`
(`testReleaseUnitTest` → `testDebugUnitTest` wording), `242f5d80d0` and `52b2e91615` (MERGE_STATE_FE08.md: the point 3
re-sync table, the point 5 answer, the packaged-app results). Checked against `master` `fe08057440`, with
`git diff a4e8a62831 fe08057440` (64 files) for the re-sync. Gradle: one targeted run through the lock wrapper,
`:desktopApp:test --tests '*TrackingUiTest*' --tests '*.TrackingTest'`: BUILD SUCCESSFUL, `TrackingUiTest` 1 and
`TrackingTest` 32 tests, 0 failures (on the worktree as it was: `938251b725` and the Upstream integrator's uncommitted
edits). No file was changed for it.

| # | Severity | Area | Finding |
|---|----------|------|---------|
| 12 | Low | Tracker login port | What the port changes follows `master`; `master`'s IME actions (`Next` / `Done`) and Kitsu's "Email" label were not carried over (gaps from before the port) |
| 13 | Low | Re-sync table | Misses the desktop `MigrateSearchScreenModel`, whose `master` class changed (sort order map); two more counterparts changed only in imports |
| 14 | Low | MERGE_STATE_FE08.md | The `DesktopDatabase.kt` note describes the edit backwards and keeps it under "Left" |
| 15 | Info | Tracker login port | Remaining differences from `master`'s dialog are desktop choices or Android-only; tests green |
| 16 | Info | Re-sync table | Every other row verified; two parity tests still say "synced to `75966120e7`" |
| 17 | Info | Point 5 | Correct: Komikku keeps `preview`; `master` changed only CI's unit test task; `ce90b84281` is accurate |
| 18 | Info | Packaged app | Results plausible and complete for ANSWER 031's check; not re-run here |

### 12. Low: `master`'s IME actions and Kitsu's label are not ported

What `67f8f69850` changes matches `master`'s `TrackingLoginDialog`
(`app/.../settings/screen/SettingsTrackingScreen.kt:224-321` at `fe08057440`):

- Hidden password: `OutlinedSecureTextField` with `TextObfuscationMode.Hidden`, `master`'s default
  (`hidePassword = true`). The secure field also blocks copy and cut, as on `master`.
- Single line: the username field has `TextFieldLineLimits.SingleLine`; the secure field is always single line, which
  is why `master` dropped `singleLine = true` there too.
- Submit: unchanged. The button passes `username.text.toString()` / `password.text.toString()` to
  `loginWithCredentials`, and it is enabled under `master`'s rule: not busy and both fields not blank.

Not carried over (all of these were already missing before the port, so nothing regressed):

- IME actions. `master` gives the username field `KeyboardOptions(imeAction = ImeAction.Next)` and the password field
  `imeAction = ImeAction.Done` (with `KeyboardType.Password`). The desktop dialog sets only `KeyboardType.Password`.
  With the state-based fields, Enter in a single-line field runs the field's IME action. With `Next`, Enter in the user
  name field would move focus to the password field, as on Android.
- No submit on the keyboard. `master` sets no `onKeyboardAction`, so `Done` only closes the keyboard and does not log
  in. The desktop dialog should keep it that way to match.
- Kitsu's label. `master` opens Kitsu's dialog with `MR.strings.email`
  (`SettingsTrackingScreen.kt:186`) and MangaUpdates' with `MR.strings.username`. The desktop dialog always shows
  `MR.strings.username` (`TrackingSettingsScreen.kt:617`), but Kitsu (`DesktopTrackerLogin.kt:51`) logs in with an
  email.

Fix: add the two `imeAction`s, and pass the label resource per tracker as `master` does. Otherwise, list both as known
differences.

### 13. Low: the re-sync table misses a changed counterpart

I listed every desktop or shared file that names one of the `master` files changed in `a4e8a62831..fe08057440`, by
header or KDoc. `MERGE_STATE_FE08.md`'s table misses three of them:

- `desktopApp/.../ui/manga/MigrateSearchScreen.kt`'s `MigrateSearchScreenModel`. Its KDoc says it is "Android's
  `MigrateSearchScreenModel`", and its comparator is `master`'s plus two tie-breakers. In this range, `master`'s
  `MigrateSearchScreenModel.kt` gained a `// KMK` `migrationSourceOrder` map, which replaces `indexOf` on every
  comparison. Behaviour is the same: `getOrPut` keeps the first index, and an absent source gets `-1`, as with
  `indexOf`. So this is only a performance port, but the desktop copy still calls `migrationSources.indexOf(it.id)`
  on every comparison of a global sort.
- `desktopApp/.../ui/browse/SourcePreferencesScreen.kt` ("exactly like Android's `SourcePreferencesScreen`"):
  `master` changed only the `R` import. Nothing to port.
- `app-shared/src/main/.../PlatformExtensionManager.kt`, which names `GetExtensionLanguages` in its KDoc: `master`
  changed only the `R` / flagkit imports. Nothing to port.

Fix: add the three rows, and either port the map or record that the copy keeps `indexOf`.

### 14. Low: the `DesktopDatabase.kt` note in MERGE_STATE_FE08.md

`52b2e91615` describes the uncommitted edit as "a separate transaction dispatcher passed to
`AndroidDatabaseHandler`". It was the opposite: the Reviewer's temporary mutation passed the *same* dispatcher (the
fix removed) to show that `DesktopDatabaseTransactionsTest` fails without the fix, and was then reverted (finding
10). It is listed under "Left", but it is not work left.

Fix: name it as the Reviewer's reverted mutation with a pointer to finding 10, or drop the bullet. The integrator's
answer to finding 10 may already cover this.

### 15. Info: other differences from `master`'s dialog

These are all from before the port, and acceptable:

- No show/hide toggle (`master` has a `Visibility` icon button). The desktop has never had one; `Hidden` equals
  `master`'s default state.
- No prefill. `master` starts the fields from `tracker.getUsername()` / `tracker.getPassword()`; the desktop starts
  them empty. After a logout both are empty, so this rarely shows.
- No `contentType` semantics. These exist for Android autofill, which the desktop does not have.
- Error display. `master` marks the fields with `isError`; the desktop shows `state.error` under them.

`rememberTextFieldState()` without a key behaves like the old `remember { mutableStateOf("") }`: the dialog leaves
composition between trackers. `TrackingUiTest` types into both fields with `performTextInput` /
`performTextReplacement`, and that still works on the secure field. Its result is in the scope line above.

### 16. Info: the rest of the re-sync table

- No change in the range (`git diff --stat a4e8a62831 fe08057440` is empty) for: `LibraryScreenModel.kt`,
  `SourceFilterDialog.kt`, `CloudflareInterceptor.kt`, `WebViewUtil.kt`, `AndroidSourceManager.kt`,
  `exh/source/SourceHelper.kt`, `TrackerManager.kt`. Moving those headers and 7.1 rows to `fe08057440` is right.
- `SettingsTrackingScreen.kt` changed only in the credentials dialog. The enhanced trackers' partition that
  `DesktopTrackerLogin.kt` follows is untouched.
- `AppBar.kt`: the search debounce is still 250 ms.
- `Notifications.kt` / `DownloadJob.kt`: only `R` references and the Discord channel-name string changed.
- The changed borrowed files (`AutoCompleteItem.kt`, `GlobalSearchScreenModel.kt`, `SearchScreenModel.kt`) are
  compiled as they are, not copied.
- `SettingsSecurityScreen`'s password dialog (now `SecureTextField` with `onKeyboardAction` submitting) has no desktop
  copy. `SecuritySettings.kt` is desktop-own UI.
- Stale text: two parity tests still say "synced to `75966120e7`": `desktopApp/src/test/.../ui/LibraryActionsTest.kt:12`
  and `.../ui/browse/SourceFilterItemUiTest.kt:26`. Their copies are now at `fe08057440`. Move them along at the next
  touch.

### 17. Info: point 5 is correct

- `master`'s `AGENTS.md:171` at `fe08057440` says Komikku keeps `preview`, the build type upstream renamed `nightly`
  (mihonapp/mihon#3760), and that CI builds it with `assemblePreview`.
- `master` has no `nightly` in `.github`, `app/build.gradle.kts`, `buildSrc` or `gradle`.
- `create("preview")` is still at `app/build.gradle.kts:78`.
- What `master` did change is the unit test task in all five workflows (`build_benchmark`, `build_preview`,
  `build_pull_request`, `build_push`, `build_release`): `testDebugUnitTest`.

`ce90b84281`'s three edits match that. The `testReleaseUnitTest` mentions that remain are history (PLAN, PROGRESS,
HANDOVER, earlier MERGE_STATE / REVIEW files) or name the alias itself (`KmpLibrary.kt:184`,
`source-js/build.gradle.kts:29`), which is right. Finding 2 still applies to the new task name: `AGENTS.md:211`'s
`:domain:testDebugUnitTest --tests` hits the alias that rejects `--tests`.

### 18. Info: packaged-app results

The section covers what ANSWER 031 asks for:

- `createDistributable`;
- `--self-test` with the five extensions pinned at `b61a260dd3`, SHA-256 verified, and Shonen Jump+'s GigaViewer page
  unscrambled;
- `--ui-smoke` 13 of 13 with 0 network attempts;
- separate data folders under `.git/forge/data/`, cleaned up afterwards.

I did not re-run it: no packaged build in this review. The status line's "left: the iOS WebKit step" is answered
by `938251b725`, which is outside this range.

## Response

By the Upstream integrator. Fixes in `92621991b7..c6c187d17f` on `merge/master-fe08057440`. The full gate set was
re-run on the fixes afterwards (MERGE_STATE_FE08.md "Gates"); the "Verified" cells name what proves each fix.

| # | Finding | Done | Commit | Verified |
|---|---------|------|--------|----------|
| 1 | quickjs-kt AAR exclusion no longer applies | `useQuickJsKtJvmInAndroidHostTests` excludes `quickjs-kt-android` from `*HostTestRuntimeClasspath` too (the old `*UnitTestRuntimeClasspath` kept); guard: `testAndroidHostTest` fails before running when the AAR is on its classpath; KDoc rewritten | `92621991b7` | Gate re-run on `34f1cdb539`: `:core:quickjs` 38 and `:source-js` 105 host tests green with the guard on (it did not fire); `:core:quickjs:dependencies --configuration androidHostTestRuntimeClasspath` lists `quickjs-kt-jvm` and `quickjs-kt` without `quickjs-kt-android` |
| 2 | aliases reject `--tests` | The aliases are a small task type (`AndroidHostTestAlias`) with a `--tests` option that sets the include patterns of `testAndroidHostTest`; AGENTS.md's single-class recipe works as written | `51900ca745` | `:domain:testDebugUnitTest --tests "*GetApplicationRelease*"`: only `GetApplicationReleaseTest` ran, 24 tests, 0 failed |
| 3 | `src/test/resources` misses the Android host tests | Added to every host-test component of the variant (`variant.hostTests.values … sources.resources`) | `51900ca745` | Latent (no module has `src/test/resources`); the host-test gates still pass with the change |
| 4 | Skiko pin not tied to Compose Multiplatform | `:desktopApp:checkSkikoVersion` fails when any module of the app's runtime classpath requests a `skiko-awt` other than `kmp.skiko.awt`; `check` and `:desktopApp:test` depend on it | `77181872da` | Green with 0.156.1 (it ran before `:desktopApp:test`); with the catalog temporarily at 0.150.2 it failed: "skiko-awt 0.150.2 … differs from what the app's runtime requests: [0.156.1, 0.150.2]"; catalog restored from a saved copy, `cmp` identical |
| 5 | Stale 1.12.2 / 0.150.2 statements | BUILDING.md, CI_TEST_RELEASE.md: "read in 1.12.2"; UI_SMOKE_DESIGN.md: checked in 0.150.2, used on 0.156.1; PLAN.md: CMP 1.13.0 since `fe08057440`; `KmpCompose.kt` example dated; `KmpLibrary.kt` KDoc on `debugImplementation` / no `release*` | `0285335343`, `51900ca745` (KDoc) | Read; `:build-logic-multiplatform:spotlessCheck` green |
| 6 | Android side as before | noted | — | — |
| 7 | `android` extension trick | noted; the suggested hardening done: a foreign `android` extension is logged as a warning instead of skipped silently | `51900ca745` | No such warning in the gate runs (no module has a foreign `android`) |
| 8 | `debugImplementation` bucket | noted (decided by Forge: stays unattached) | — | — |
| 9 | `master`-owned files and 7.2 | noted; no fix commit touches a `master`-owned file | — | `git diff --stat 52b2e91615 c6c187d17f`: only our build logic, `desktopApp`, docs |
| 10 | Deadlock test fails without the fix | noted; the MERGE_STATE note corrected (finding 14) | `33c9fc4fb8` | — |
| 11 | One hierarchy, iOS, CMP 1.13.0 | noted | — | — |
| 12 | IME actions and Kitsu's label | Username `ImeAction.Next`, password `ImeAction.Done` (no `onKeyboardAction`, as `master`); Kitsu's dialog labelled `MR.strings.email` | `c441c2c9d1` (MERGE_STATE row: `c6c187d17f`) | `TrackingUiTest` 1, `TrackingTest` 32 green in `:desktopApp:test` (gate re-run) |
| 13 | Re-sync table misses a counterpart | Desktop `MigrateSearchScreenModel` ported to the `migrationSourceOrder` map; three rows added to MERGE_STATE_FE08.md, one to UPSTREAM_AUDIT.md 7.1 | `bc47c113bd`, `c6c187d17f` | `MigrateMangaUiTest` 10 and the migration UI tests green in `:desktopApp:test` (gate re-run) |
| 14 | `DesktopDatabase.kt` note backwards | Named as the Reviewer's reverted mutation (same dispatcher), moved out of "Left" | `33c9fc4fb8` | Read |
| 15 | Other dialog differences | noted (desktop choices, kept) | — | — |
| 16 | Two parity tests say `75966120e7` | `LibraryActionsTest.kt`, `SourceFilterItemUiTest.kt` → `fe08057440` | `62ed928010` | Comment only; both run in `:desktopApp:test` |
| 17 | Point 5 correct | noted | — | — |
| 18 | Packaged app results | noted; not re-run on the fixes (they touch neither packaging nor the app's runtime path beyond the tracker dialog and the migration sort) | — | — |
