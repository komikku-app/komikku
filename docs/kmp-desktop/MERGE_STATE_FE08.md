# Merge of `master` (`fe08057440`) into `multiplatform`: state

Status: Upstream integrator — done: points 1 and 2 of INSTRUCTION 033 (build logic on the Android KMP library
plugin; Compose Multiplatform 1.13.0 / material3 1.13.0 / Skiko 0.156.1, decided), point 3 (desktop copies re-synced),
point 5 (no rename; CI's unit test task wording), all gates, Android, desktop and iOS Gradle tests green, the packaged
macOS app's self-test with real extensions and UI smoke passed, iOS WebKit step 26 of 26 — left: point 4 (not in
this brief). The review REVIEW_MERGE_FE08.md is answered (its "Response") and every gate was re-run green on the fixes (`34f1cdb539`). The re-review's R1 is fixed (`150c2d04a2`); `multiplatform` `89c83e2a6d` is merged in (`deb8bbefa7`, no conflict), gates green on it.

Branch `merge/master-fe08057440`: `0a913a617c` merges `master` `fe08057440` (30 commits after `a4e8a62831`) with no
textual conflict; `f0b4d7827e` moves our catalog's `android-gradle` mark to 9.4.1 and adds
`DesktopDatabaseTransactionsTest`. Not pushed.

## Point 1: the build logic under Gradle 9.8.2 / Android Gradle plugin 9.4.1

### The error

`master`'s `mihon.plugins.kotlin.multiplatform` (`gradle/build-logic/src/main/kotlin/PluginKotlinMultiplatform.kt`)
now applies `com.android.kotlin.multiplatform.library` instead of `com.android.library` and configures the target with
`kotlin { android { minSdk; compileSdk; enableCoreLibraryDesugaring } }`. Our `configureKmpLibrary()` still called
`kmp.androidTarget()` and configured `LibraryExtension` source sets, so every module on `mihon.library.kmp` failed at
configuration: "Enabled `androidTarget()` target is not compatible with 'com.android.kotlin.multiplatform.library'
plugin ... migrate to 'android()' DSL".

### What the new plugin needs, and what changed

All in our build logic (`gradle/build-logic-multiplatform/.../KmpLibrary.kt`, `KmpCompose.kt`) and our own scripts;
`master`'s `gradle/build-logic`, catalogs and wrapper untouched, no `master`-owned module script changed.

1. **No `androidTarget()`.** The Android target is created by `master`'s plugin; ours looks it up
   (`targets.withType<KotlinMultiplatformAndroidLibraryTarget>().single()`, public helper `androidTarget()`).
2. **Top-level `android {}` in `master`'s scripts.** The six swapped scripts (`core-metadata`, `core/archive`,
   `core/common`, `data`, `domain`, `presentation-core`) keep `master`'s top-level `android { namespace = … }`
   (`data` nests `sqldelight {}` in it). The Android KMP library plugin has no project-level `android` extension (it is
   `kotlin { android {} }`), so our plugin registers the same target object as the project extension `android` (type
   `KotlinMultiplatformAndroidLibraryTarget`) when no `android` exists. The scripts stay byte-identical to the merge
   result; no new hook. **Accepted (Forge)**; the reason is in `KmpLibrary.kt`'s KDoc and UPSTREAM_AUDIT.md 7.2.
3. **Top-level dependency configurations.** `com.android.library` created `api`, `implementation`, `compileOnly`,
   `runtimeOnly`, `testImplementation`, `testCompileOnly`, `testRuntimeOnly`, `debugImplementation`; KMP with the new
   plugin creates none ("Configuration with name 'api' not found"). `master`'s scripts use them, so our plugin creates
   them (when absent) as plain dependency scopes; `mirrorDependencies` copies them to `jvmShared*` as before.
   `debugImplementation` (`presentation-core`: `libs.androidx.compose.uiTooling`) has no variant to go to: the new
   plugin builds one variant; the app adds ui-tooling to its own debug build (`app/build.gradle.kts`). It stays an
   unattached bucket. **Decided (Forge):** dropped: `presentation-core`'s debug ui-tooling goes nowhere; the app's own
   debug build has ui-tooling (`app/build.gradle.kts`, `debugImplementation(libs.androidx.compose.uiTooling)`).
4. **Android inputs in `src/main`.** The new plugin reads manifest, `res`, `assets` and Java resources from
   `src/androidMain` only and has no source-set DSL to move them. Our plugin adds the module's existing
   `src/main/AndroidManifest.xml`, `src/main/res`, `src/main/assets`, `src/main/resources` to the single variant with
   the variant API (`androidComponents.onVariants { sources.manifests.addStaticManifestFile / res / assets /
   resources.addStaticSourceDirectory }`), and switches Android resources on (`androidResources { enable = true }`,
   off by default in this plugin) only for a module with `src/main/res`. What exists today: every module's
   `src/main/AndroidManifest.xml` (or `src/androidMain/AndroidManifest.xml`) is an empty `<manifest />`; the only
   `res` is `presentation-core/src/main/res` (`values`, `values-night`); no module has `src/main/assets`,
   `src/main/resources` or `src/test/resources`.
5. **Unit tests.** The new plugin runs Android host tests only after `withHostTest {}`: Kotlin source set
   `androidHostTest` (was `androidUnitTest`), task `testAndroidHostTest` (was `testDebugUnitTest` /
   `testReleaseUnitTest`). Our plugin calls `withHostTest {}` for a module that has tests (`src/test/…`): a module
   without tests (`source-api`, `source-local`) calls it in `master`'s own script, and a second call fails ("Android
   host tests have already been enabled"). `androidHostTest` depends on `jvmSharedTest` (lazily, it exists only after
   `withHostTest`). `testDebugUnitTest` and `testReleaseUnitTest` are registered as aliases of `testAndroidHostTest` (empty in a module
   without host tests, e.g. `core-metadata`, so the root task does not fail there), so CI's root
   `testDebugUnitTest` (`master` moved its CI from `testReleaseUnitTest` in this merge) still runs these modules'
   tests. `master`'s own KMP modules (`i18n*`,
   `source-api`, `source-local`) have no aliases (as on `master`).
6. **Compose.** `KmpCompose.kt` no longer sets `LibraryExtension.buildFeatures.compose`: the new plugin has no build
   features; the Compose compiler plugin applies to every Kotlin compilation.
7. **`verifyBorrowedSources`** (`SourceBorrowing.kt`): `:app-shared`'s Android compile is `compileAndroidMain` now
   (was `compileDebugKotlinAndroid`; the new plugin has one variant). `app`'s `compileDebugKotlin` sources include
   the generated `BuildConfig` (AGP 9's built-in Kotlin), and Gradle 9 refuses to read them before
   `generateDebugBuildConfig` ran ("Querying the mapped value ... before task ':app:generateDebugBuildConfig' has
   completed is not supported"): the check now depends on the two compile tasks' `sources` (their producers, not
   the compiles). `BUILDING.md`: `:source-js:compileAndroidMain`.
8. **Our scripts:** `source-js` (`androidTarget()` → `kotlin { android { namespace; withHostTest {} } }`, the
   quickjs-kt JVM swap on `androidHostTestRuntimeOnly`, the two aliases); `app-shared`
   (`defaultConfig.consumerProguardFiles` → `optimization.consumerKeepRules.file`, as `master`'s `source-api`).

9. **Gradle deprecations** (`--warning-mode all`, configuring `domain`, `presentation-core`, `source-js`,
   `app-shared`, `app`): ours was `val checkMultiplatformCatalog by tasks.registering` (Gradle 9.6 deprecation, the
   one `master` fixed in `gradle/build-logic`), now `tasks.register(…)`. Left: `Configuration.setVisible(boolean)`
   (removed in Gradle 11) from the Android Gradle plugin 9.4.1 itself (`BasePlugin.createAndroidJdkImageConfiguration`,
   `KotlinMultiplatformAndroidPlugin.configureExtension`), not from our code. No Kotlin hierarchy warning in any run.
   UPSTREAM_AUDIT.md 7.2's reason for the plugin hooks now names `com.android.library`'s built-in Kotlin (AGP 9).

Plugins: no BLOCKED. With Gradle 9.8.2 / Android plugin 9.4.1 every project configures with the versions we have:
Compose Multiplatform Gradle plugin 1.12.2, SQLDelight, moko-resources, Kotlin Multiplatform with the iOS targets,
aboutLibraries 15 (`master`'s).

## Point 2: `master`'s Compose BOM 2026.12.00 code against Compose Multiplatform

With point 1 done, `:desktopApp:compileKotlin` reached the compilers and failed in `:presentation-core:compileKotlinDesktop`
(the downstream modules could not compile after it). Missing in Compose Multiplatform 1.12.2 / JetBrains material3
`1.11.0-alpha03` (= androidx material3 `1.5.0-alpha14`; checked in the desktop jar), present in androidx material3
`1.5.0` (the BOM's):

| API | Used by (`master`'s change) |
|-----|------------------------------|
| top-level `androidx.compose.material3.ExposedDropdownMenu` (import; 1.11.0-alpha03 has it only as a member of `ExposedDropdownMenuBoxScope`) | `presentation-core/.../components/SettingsItems.kt` (shared), `app/.../browse/source/browse/AutoCompleteItem.kt` (borrowed) |
| `rememberSliderState(value, steps, trackRange = …)` (1.11.0-alpha03: `rememberSliderState(value, steps, onValueChangeFinished, valueRange)`) | `presentation-core/.../components/material/Slider.kt` (shared, single-value range hook ours) |
| `Slider(state, modifier, enabled, onValueChange, onValueChangeFinished, colors, interactionSource, thumb, track)` (1.11.0-alpha03: `Slider(state, modifier, enabled, colors, interactionSource, thumb, track)`, no `onValueChange` / `onValueChangeFinished`) | same `Slider.kt` |

The other borrowed files `master` changed need nothing new: `GlobalSearchScreenModel.kt` and `SearchScreenModel.kt`
(no Compose API change). `AppBar.kt` is not borrowed (desktop has its own copy, see "Left"); its new
`TextFieldDefaults.decorator(state, …, lineLimits, outputTransformation)` does not reach the desktop compile.

**Decided (Forge): Compose Multiplatform 1.13.0 + material3 1.13.0 + Skiko 0.156.1 stay** (INSTRUCTION 033 point 2's
first choice). What was tried: Compose Multiplatform **1.13.0** with JetBrains material3
**1.13.0** (= androidx material3 `1.5.0`, exactly the BOM's; both on Maven Central). With them everything compiles:
`:presentation-core`, `:app-shared:compileKotlinDesktop`, `:desktopApp:compileKotlin`, no new warning, no file forked,
no source change in shared code. Two commits: `22c9953562`
(`gradle/multiplatform.versions.toml`: the two versions and the comment) and `f407dbab15` (Skiko 0.150.2 → 0.156.1,
the one Compose Multiplatform 1.13.0 brings, for `:desktop:android-compat`'s `skiko-awt`; Skiko 0.156 made
`FontStyle.weight` a `FontWeight` value class, so `DesktopFonts.kt` reads `.weight.value` in two places). Without the
Skiko bump, 5 desktop tests failed with `NoSuchMethodError` at `DesktopFonts.kt:71` (two Skikos on the classpath:
`DesktopSelfTestTest` 2, `NotificationSelfTestTest` 1, `TextInterceptorShapeTest` 2). The desktop tests below ran on
1.13.0 with Skiko 0.156.1. The packaged-app smoke on it: see "Packaged macOS app".

## Gates

Re-run on head `34f1cdb539` (the review fixes `92621991b7..c6c187d17f` and the Response; first run of the gates on
`52b2e91615`), JDK 21 through the lock wrapper, every test task with `--rerun` so none was taken from an earlier
run. Not re-run: the iOS WebKit simulator step and the packaged macOS app (both on `52b2e91615`); the fixes touch no
iOS source, no `:source-js` code and no packaging (only our build logic, `desktopApp` and docs).

| Gate | Result |
|------|--------|
| `:build-logic-multiplatform:spotlessCheck` | green |
| `:build-logic-multiplatform:checkMultiplatformCatalog` | green |
| `spotlessCheck` | green |
| `:app:verifyBorrowedSources` | green (95 app files compiled by `:app-shared` only, 241 also copied for desktop) |
| Android host tests through the alias (`:domain`, `:core:common`, `:core:quickjs`, `:source-js`, `:core-metadata`, `:core:preference`, `:app-shared`, `:source-api` `testReleaseUnitTest`) | green: `domain` 122, `core:common` 3, `core:quickjs` 38 (2 skipped), `source-js` 105; 0 failed (the others have no Android tests). The quickjs-kt guard (review 1) ran in `:core:quickjs` and `:source-js` and did not fire; `:core:quickjs:dependencies --configuration androidHostTestRuntimeClasspath` shows `quickjs-kt-jvm` and `quickjs-kt` with no `quickjs-kt-android` |
| Alias with `--tests` (review 2): `:domain:testDebugUnitTest --tests "*GetApplicationRelease*"` | green: only `GetApplicationReleaseTest` ran, 24 tests, 0 failed |
| `:desktopApp:checkSkikoVersion` (review 4) | green with `skiko-awt` 0.156.1; with the catalog temporarily at 0.150.2 it fails ("skiko-awt 0.150.2 … differs from what the app's runtime requests: [0.156.1, 0.150.2]"); the catalog was restored from a saved copy, `cmp` identical, tree clean |
| `:data:desktopTest --tests '*DesktopDatabaseTransactionsTest'` | green, 1 test |
| `:app-shared:compileKotlinDesktop` | green |
| `:desktopApp:compileKotlin` | green |
| `:desktopApp:test` (CMP 1.13.0, Skiko 0.156.1) | 652 tests, 0 failed, 1 skipped (incl. `TrackingTest` 32, `TrackingUiTest` 1, `MigrateMangaUiTest` 10, the migration UI tests, `LibraryActionsTest`, `SourceFilterItemUiTest`) |
| desktop tests of `:core:common` 19, `:core:archive` 9, `:core-metadata` 2, `:source-local` 2, `:source-js` 154, `:core:preference` 22, `:data` 7, `:desktop:android-compat` 133, `:desktop:extension-runtime` 39 | 387 tests, 0 failed, 2 skipped |
| `:app:testDebugUnitTest` | 96 tests, 0 failed, 1 skipped |
| iOS, as `build_ios_check.yml` (Gradle part): `:source-js:compileKotlinIosArm64 :source-js:compileKotlinIosSimulatorArm64 :source-js:compileTestKotlinIosArm64 :source-js:iosSimulatorArm64Test` | green, 176 tests, 0 failed |
| iOS WebKit step, as `build_ios_check.yml` (the `:source-js` test binary as a simulator app, `KMK_WEBKIT_REQUIRED=1`, the workflow's own script, iOS 27.2 simulator), head `52b2e91615` | **26 of 26** (`WKWebViewHostWebViewTest` 18, `WebViewBridgeTest` 6, `IosJsSourceRuntimeWebViewTest` 2), wait status 0, on the second run. The first run (simulator just booted from cold) failed 15: the once-per-process probe got no JavaScript result from a web view within its 10 s ("WebKit does not run in this process"), so every test needing WebKit failed and the 11 others passed; the same binary passed 26 of 26 at once on the next boot. Recorded as a cold-boot flake of the probe, not of the merge (no iOS source or Kotlin change in it). The test app was uninstalled, the simulator shut down, the bundle deleted |
| `:app:compileDebugKotlin` | green |

## `multiplatform` merged in (`89c83e2a6d`)

`deb8bbefa7` merges `origin/multiplatform` at `89c83e2a6d` (21 commits: the desktop backup cancel fixes and their
tests, the real test extensions re-pinned to Keiyoushi `b61a260dd3`, docs) into this branch, with a merge commit. No
conflict: the two sides share no changed file (11 files from `multiplatform`, none in our build logic). Before it,
`150c2d04a2` fixed the re-review's R1 (the quickjs-kt guard now counts classpath entries with quickjs-kt's classes;
seen firing with the exclusion removed, REVIEW_MERGE_FE08.md "Response to the re-review").

Configuration cache: not used by this project (no `org.gradle.configuration-cache` in `gradle.properties`, no
`--configuration-cache` in any workflow), so the guard was not run with it.

Gates on the merged head `deb8bbefa7` (JDK 21, lock wrapper, test tasks with `--rerun`):

| Gate | Result |
|------|--------|
| `spotlessCheck` | green |
| `:build-logic-multiplatform:spotlessCheck` | green |
| `:build-logic-multiplatform:checkMultiplatformCatalog` | green |
| `:app:verifyBorrowedSources` | green (95 app files compiled by `:app-shared` only, 241 also copied for desktop) |
| `:desktopApp:test` (with `checkSkikoVersion`) | 657 tests, 0 failed, 1 skipped (652 before plus the backup cancel tests from `multiplatform`) |
| desktop tests of `:core:common` 19, `:core:archive` 9, `:core-metadata` 2, `:source-local` 2, `:source-js` 154, `:core:preference` 22, `:data` 7, `:desktop:android-compat` 133, `:desktop:extension-runtime` 39 | 387 tests, 0 failed, 2 skipped |

## Left

- INSTRUCTION 033 point 4 (desktop deadlock fix): not mine in this brief.
- Checked, nothing to do: `compileJvmSharedMainKotlinMetadata` is listed in the `mihon.library.kmp` modules but
  KGP skips it (`SKIPPED`: a source set shared only by JVM-like targets has no metadata compilation).

Not work left, for the record: the uncommitted edit of `data/src/desktopMain/kotlin/tachiyomi/data/DesktopDatabase.kt`
seen in this worktree during this work was the Reviewer's temporary mutation (REVIEW_MERGE_FE08.md finding 10): it
passed the *same* dispatcher (`queryDispatcher`) as `AndroidDatabaseHandler`'s transaction dispatcher, the behaviour
before the fix, to show that `DesktopDatabaseTransactionsTest` fails without it (12 of 300 transactions after 30 s),
and was reverted byte for byte. The earlier wording ("a separate transaction dispatcher") had it backwards.

## Desktop copies (INSTRUCTION 033 point 3)

Found by the headers ("synced to" / "follows `master`" / "counterpart of") and UPSTREAM_AUDIT.md 7.1, then each
checked with `git diff a4e8a62831..fe08057440 -- <master file>` (`67f8f69850`).

| Desktop copy | `master` file | Changed in this merge? | Done |
|--------------|---------------|------------------------|------|
| `LibraryActions.kt`, `LibraryFilterSort.kt` (`app-shared` desktopMain) | `LibraryScreenModel.kt` | no (nothing since `75966120e7`) | header and 7.1 row → `fe08057440` |
| `SourceFilterItems.kt` (`app-shared` desktopMain) | `SourceFilterDialog.kt` | no (borrowed `AutoCompleteItem.kt`, not a copy, only gained the `ExposedDropdownMenu` import) | header and row → `fe08057440` |
| `CloudflareChallenge.kt` (`core:common` desktopMain) | `CloudflareInterceptor.kt`, `WebViewUtil.kt` | no | header and row → `fe08057440` |
| `DesktopDelegatedSources.kt` | `AndroidSourceManager.kt`, `exh/source/SourceHelper.kt` | no | header and row → `fe08057440` |
| `DesktopTrackerLogin.kt` (`enhancedAvailable`) | `SettingsTrackingScreen.kt` (enhanced trackers' partition) | the file yes, the partition no | header and row → `fe08057440` |
| `TrackingSettingsScreen.kt` (7.1's list of counterparts without a row) | `SettingsTrackingScreen.kt` (credentials dialog) | yes: `TextFieldState` fields, `OutlinedSecureTextField` with `TextObfuscationMode` | **ported**: username `rememberTextFieldState` + `TextFieldLineLimits.SingleLine`, password `OutlinedSecureTextField` (`TextObfuscationMode.Hidden`: the desktop dialog has no show/hide toggle, as before); `TrackingUiTest` 1, `TrackingTest` 32, `DelegatedSourcesTest` 8 green; then (review finding 12, `c441c2c9d1`) `master`'s `ImeAction.Next` / `ImeAction.Done` (no `onKeyboardAction`, so Done does not log in) and Kitsu's `MR.strings.email` label |
| `AppInfo.kt` (follows `d126f2779f`), desktop `TrackerManager`, `DesktopSourceManager.kt` | `AppInfo.kt`, `TrackerManager.kt`, `AndroidSourceManager.kt` | no | nothing |
| `SearchDebounce.kt` (AppBar's counterpart: `SEARCH_DEBOUNCE_MILLIS` only) | `AppBar.kt` | yes, only the search field (`TextFieldDefaults.decorator`); the constant is still 250 | nothing to port |
| desktop `Notifications.kt` (ids), `DownloadJob.kt` (companion) (`app-shared` desktopMain) | `Notifications.kt`, `DownloadJob.kt` | yes, only Android `R` imports | nothing to port |
| `MigrateSearchScreen.kt`'s `MigrateSearchScreenModel` (`desktopApp` ui/manga; missed at first, review finding 13) | `MigrateSearchScreenModel.kt` | yes: a `// KMK` `migrationSourceOrder` map instead of `indexOf` on every comparison (same order) | **ported** (`bc47c113bd`), KDoc "synced to `fe08057440`", 7.1 row added; `MigrateMangaUiTest` 10 and the migration UI tests green |
| `SourcePreferencesScreen.kt` (`desktopApp` ui/browse; review finding 13) | `SourcePreferencesScreen.kt` | yes, only the `R` import | nothing to port |
| `PlatformExtensionManager.kt` (`app-shared`; names `GetExtensionLanguages`; review finding 13) | `GetExtensionLanguages.kt` | yes, only `R` / flagkit imports | nothing to port |

Named in INSTRUCTION 033, but there is no desktop copy: the password dialogs of `SettingsSecurityScreen` /
`SettingsConnectionScreen` (desktop `SecuritySettings.kt` and the app lock are desktop-own UI without a header), the
page preview slider (`exh/pagepreview`: no desktop page preview; the reader's slider in `ReaderScreen.kt` is
desktop-own, a plain `Slider(value, onValueChange)`), the source search box (`SourceSearchBox.kt`: not borrowed, no
desktop copy), related titles' locale (`RelatedMangasScreen.kt`, `LocalLocale`: no desktop related-titles screen).
`AboutScreen.kt` (channel "FOSS" / "Stable"): the desktop About has its own channel line and no FOSS build. No borrowed
file was forked.

## Point 5: `preview` → `nightly`

Nothing to rename: `master` did not rename `preview`. Its `AGENTS.md` (merged) says `preview` is the build type
upstream calls `nightly` and Komikku keeps the name `preview` (CI builds `assemblePreview`); no `nightly` anywhere in
`master`'s workflows or `app/build.gradle.kts`. What `master` did change is CI's unit test task: `testReleaseUnitTest` →
`testDebugUnitTest` (its five workflows, `AGENTS.md`). Our wording follows (`ce90b84281`, text only):
`build_desktop.yml` (a comment), `BUILDING.md` (three places), `KmpLibrary.kt`'s KDoc. In our KMP modules both task
names are aliases of the same host tests, so nothing more than text. History documents (PLAN.md, earlier MERGE_STATE /
REVIEW files) keep the old name.

## Packaged macOS app (ANSWER 031's check, on Compose Multiplatform 1.13.0)

- `:desktopApp:createDistributable`: BUILD SUCCESSFUL (app image 259 MB).
- `--self-test` with the real extensions (`.github/scripts/desktop_test_extensions.sh fetch`, the list as on
  `multiplatform`: Keiyoushi `b61a260dd3`, all 5 downloaded and SHA-256 verified): exit 0, SELF-TEST PASSED, 15 lines
  OK (runtime modules 35, zip file system, dex2jar fixture, EC crypto, charsets, locale data, Skia text with 9 scripts,
  SQLite 3.50.1, zstd, QuickJS; Kagane 1.6.42 189 classes, MangaDex 1.6.7 152, Sleepy Translations 92, Weeb Central 68,
  Shonen Jump+ 128 with the GigaViewer page unscrambled).
- `--ui-smoke` through `desktop_ui_smoke.sh`: exit 0, UI-SMOKE PASSED, 13 of 13 steps, 0 network attempts (render API
  Metal, window 1280x800). Screenshots of settings and reader looked right.
- Each run had its own data and temp folder under `.git/forge/data/`; the app image, the APKs and the data folders are
  deleted.

## Open questions

- None open (Forge answered points 1 and 2).
