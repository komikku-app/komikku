# Merge of `master` (`ef838f3420`) into `multiplatform`: state

Status: Upstream integrator — done: stages 1–3 (build logic and catalogs; preference properties, one Kotlin
hierarchy, the 7 conflicted Kotlin files; ANSWER 030 items 1–3; merge of `master` `75966120e7` with the updater
re-sync, `buildSrc` paths, retired patches); the review (REVIEW_MERGE_EF838.md): High, 3 Mediums and 5 Lows
fixed or listed, gates green; ANSWER 031's two local checks on the Mac (iOS, packaged app) passed — left: see
"Left" below.

Branch `merge/master-ef838f3420`, from `origin/multiplatform` `7627795c10`, merged with `master` `ef838f3420`
(`--no-ff`, stage 1) and then with `master` `75966120e7` (`--no-ff`, stage 3: the 5 updater commits up to
`cef457effa` and 9 later fixes; no conflicts). Not pushed.

## Done (stage 1)

- `buildSrc/` deleted (as on `master`). Our build logic moved to our own included build
  `gradle/build-logic-multiplatform/` (catalogs `libs`, `mihonx`, `kmp`), registered with one `// KMK` block in
  `settings.gradle.kts` (`pluginManagement.includeBuild`). It compiles on its own
  (`:build-logic-multiplatform:compileKotlin`).
  - Plugins (IDs kept): `mihon.library.kmp` (`PluginKmpLibrary`: applies `master`'s `mihon.plugins.kotlin.multiplatform`,
    then `configureKmpLibrary()`: desktop target, `jvmShared` hierarchy, path-preserving layout),
    `mihon.library.kmp.compose` (the above + `configureKmpCompose()`), and `mihon.library.kmp.helpers` (applies nothing;
    puts our helpers on a script's classpath, used by `:source-js`). A module lists
    `alias(mihonx.plugins.kotlin.multiplatform)` then `id("mihon.library.kmp")` in one `// KMK` block, replacing
    `master`'s `alias(mihonx.plugins.android.library)` (kept commented): `master`'s `android.library` plugin applies
    `kotlin-android`, which cannot coexist with Kotlin Multiplatform ("Cannot add extension with name 'kotlin'").
  - Helpers moved unchanged except catalog accessors: `KmpLibrary.kt`, `KmpCompose.kt` (`compose.bom` →
    `libs.androidx.compose.bom`, `kotlinx.plugins.compose.compiler` → `libs.plugins.kotlin.compose.compiler`,
    desktop runtime from `kmp`), `QuickJsKt.kt` (`kmp.quickjs.kt.jvm`), `SourceBorrowing.kt`
    (`verifyBorrowedSources`, `applyAppSourceBorrowing`, `borrowAppSources`).
  - Dropped: `ComposeCatalogAccessor.kt` and the `composeLibs` catalog rename (`master` has no `compose` catalog
    any more, so the `org.jetbrains.compose` extension name no longer clashes); our `ProjectExtensions.kt` edit.
- Catalogs: `gradle/libs.versions.toml`, `mihon.versions.toml`, `sy.versions.toml` and `gradle/build-logic/` are
  identical to `master`; `kotlinx` / `androidx` / `compose` catalogs deleted. Our entries are in
  `gradle/multiplatform.versions.toml` (accessor `kmp`, `// KMK` block in `settings.gradle.kts`). Four versions there
  duplicate `libs` ones (marked `= libs`): `android-gradle`, `kotlinx-coroutines`, `xmlutil`, `okhttp`.
- `settings.gradle.kts`: `master`'s plus the two `// KMK` blocks above and our module includes.
- Module scripts re-pointed (second commit): removed catalogs mapped by library coordinates to `master`'s `libs` or our
  `kmp` (`kotlinx.*` → `libs.kotlinx.*`, `androidx.*` / `compose.*` → `libs.androidx.*`, moved entries → `kmp.*`);
  old plugin IDs → `mihonx.plugins.spotless` / `libs.plugins.*` (`kotlin("jvm")` stays without version: KGP is
  already on the classpath); `mihon.buildlogic.Config` / `getCommitCount` → `master`'s `mihon.gradle.Config` /
  `getLatestCommitCount`; the coroutines and coil BOMs (gone from `master`'s catalog) dropped from our scripts;
  `desktopApp`: `@Suppress("DEPRECATION")` on `ComposePlugin.DesktopDependencies.currentOs` (script warnings are
  errors now). `source-api` and `source-local` were `master`'s whole file at first (restored in stage 2, below).

## Conflicts (30) and their resolution

Resolved for real (9): `settings.gradle.kts`, `gradle/libs.versions.toml` (master's), `gradle/androidx.versions.toml`,
`gradle/kotlinx.versions.toml` (deleted as on master), `buildSrc/build.gradle.kts`, `buildSrc/settings.gradle.kts`,
`buildSrc/.../ProjectExtensions.kt` (deleted; content moved or dropped as above), and the four helpers git renamed
into `gradle/build-logic/src/main/kotlin/mihon/gradle/` (`KmpCompose`, `KmpLibrary`, `QuickJsKt`,
`SourceBorrowing`: moved to `gradle/build-logic-multiplatform/`, `master`'s folder untouched).

Build scripts (14): all resolved (third commit). The `plugins {}` hunks got `master`'s block + our `// KMK` block; the
hunks below first took `master`'s side and were then restored on top of `master`'s new scripts:
- `app/build.gradle.kts`: `applyAppSourceBorrowing()` restored (with `id("mihon.library.kmp.helpers")` and its import);
  `Config` / build-time helpers come from `master`'s `mihon.gradle`.
- `core-metadata`, `domain`: serialization / coroutines bundles split again (`xmlutil-core` and `coroutines-android`
  Android-only), on `libs.kotlinx.*` / `libs.xmlutil.*`.
- `core/archive`, `core/common`: Android-only AARs (`libs.archive`, `libs.unifile`, `libs.androidx.preference`,
  webkit) only in `androidMain`; `projects.core.quickjs` instead of `libs.quickJs`.
- `i18n`, `i18n-sy`, `i18n-kmk`: `master`'s scripts (now on its KMP plugin, moko handles the resources) + our
  `jvm("desktop")` after `kotlin.android {}`; our old `res.srcDir` / hierarchy lines are not needed any more.
- `presentation-core`: androidx Compose only in `androidMain`, `kmp.bundles.compose.multiplatform` in `desktopMain`;
  `master`'s `mihonx.plugins.compose` commented out (`// KMK`): it adds the Compose BOM and ui-tooling-preview to
  the top-level configurations, which `mihon.library.kmp` mirrors to the desktop target. (`app` and
  `presentation-widget` are Android-only and keep it.)
- `source-api`, `source-local`: `master`'s new scripts + `id("mihon.library.kmp")` (desktop target, `jvmShared`) and
  our source-set blocks (`jvmSharedMain` → `api(core.common)`, `desktopMain` compiling `src/androidMain/kotlin`,
  unifile in `androidMain`, desktop test deps and data dir).

Kotlin sources (7), all `master`-owned, first resolved to `master`'s version. In five of them `master`'s change was
only the preference-property style (checked: `master`'s file == the merge base with the property rewrite applied), so
their resolution is our version with the same rewrite: `MigrateSourceScreen.kt`, `SecureActivityDelegate.kt`,
`FeedScreenModel.kt`, `MigrateSourceScreenModel.kt`, `MigrationConfigScreen.kt` (done). `SourcePreferences.kt`: our
hook re-applied by hand on `master`'s property style (done). `HttpPageLoader.kt`: `master`'s file, our race hook dropped
(DECISION 028: `master`'s `6b5e905755` per-page lock covers the race); `android-fixes/httppageloader-race.patch` and
its README section deleted, `UPSTREAM_AUDIT.md`'s temporary difference removed. Our desktop `HttpPageLoaderRaceTest`
passes on `master`'s file. The Android `HttpPageLoaderTest` lives in #2023, not on `master`; it comes with a later
merge of `master`.

## Stage 2 state

Kotlin hierarchy (ANSWER 030, one hierarchy): our build logic EXTENDS the hierarchy `master`'s KMP plugin sets up.
`master`'s plugin applies the default template; `addJvmSharedGroup()` (`KmpLibrary.kt`, public) adds the
`jvmShared{Main,Test}` source sets between `common{Main,Test}` and the Android / desktop ones with explicit `dependsOn`.
`mihon.library.kmp` calls it, and so does `:source-js` (own targets incl. iOS, `mihon.library.kmp.helpers`). No module
applies a second template; no hierarchy warning in any run (`--rerun-tasks` on `:core:common`, `:source-api`), nothing
suppressed.

Preference properties (`master` `a882e032ec` / `c8aa208df1`): every zero-argument call of a preference property on a
preferences receiver (`xPreferences.y()`, `Injekt.get<XPreferences>().y()`, `with(prefs) { y() }`) in our code became
the property (`app-shared`, `desktopApp` main and tests, our hook files in `app/`). The property names come from
`master`'s preference classes; the rest was fixed from the compiler's positions. No preference changed meaning on
`master` in what we use (keys and defaults unchanged per `a882e032ec`), so nothing needed a design decision.

Compiles that pass: desktop (`compileKotlinDesktop`) of every KMP module incl. `:app-shared`, `:source-js` (main,
tests and Android too); `:desktopApp:compileKotlin` and `:desktopApp:compileTestKotlin`; `:app:compileDebugKotlin`
(with `:app-shared:compileDebugKotlinAndroid`); `:app:verifyBorrowedSources`.

Test runs (this source state): `:desktopApp:test` 650 tests, 0 failed, 1 skipped; desktop tests of `:core:common`,
`:core:archive`, `:core-metadata`, `:source-local`, `:source-js`, `:core:preference`, `:data`,
`:desktop:android-compat`, `:desktop:extension-runtime` 386 tests, 0 failed, 2 skipped; Android `testDebugUnitTest`
(`app`, `core:common`, `core:quickjs`, `domain`, `source-js`) 333 tests, 0 failed, 3 skipped; `testReleaseUnitTest`
(the CI gate, `:app:compileReleaseKotlin` executed) the same 333 tests, 0 failed, 3 skipped.

## ANSWER 030 items

- **(1) Hook list:** UPSTREAM_AUDIT.md 7.2 "Build files" lists the `master`-owned build files with hooks: the nine
  module scripts with a plugin hook (6 swap `master`'s `android.library` for `master`'s KMP plugin + ours; `source-api`,
  `source-local` add ours; `app` adds the helpers plugin), `presentation-core`'s commented `mihonx.plugins.compose`,
  each with its reason; also the `i18n` scripts' `jvm("desktop")` and `settings.gradle.kts`.
- **(2) Spotless:** `gradle/build-logic-multiplatform/build.gradle.kts` applies Spotless with `master`'s
  `gradle/build-logic` configuration (ktlint rules via `.editorconfig`, trim, end with newline), the Spotless plugin
  and ktlint versions read from `master`'s catalog (`libs.plugins.spotless`, `libs.ktlint.bom`). One command:
  `./gradlew :build-logic-multiplatform:spotlessCheck` (and `spotlessApply`). In COORDINATION.md rule 3, BUILDING.md
  "Formatting and the catalog check", and a step in `build_desktop.yml`'s `pr-check` job. Proven: a deliberate
  violation in `Plugins.kt` failed it (reverted). `master`'s root script is untouched. `app/build.gradle.kts`: our
  import moved into ktlint's order (comments are not allowed in the import list, so it is unmarked like other imports).
- **(3) Catalog check:** `:build-logic-multiplatform:checkMultiplatformCatalog` (also in that build's `check`), on
  Gradle's resolved catalogs (`libs`, `mihonx`, and `sylibs` added to our included build's settings for it): fails
  when a version key of `gradle/multiplatform.versions.toml` that `master`'s catalogs also have has another value,
  and when our catalog declares a library (group:name) `master`'s catalogs declare; each line names the key, both
  values or the `master` alias, and the file to edit. Proven with a temporary edit (reverted): `okhttp = "5.3.1"` gave
  `version "okhttp": "5.3.1" in gradle/multiplatform.versions.toml, "5.3.2" in master's gradle/libs.versions.toml.
  Edit gradle/multiplatform.versions.toml to master's value.`, and a `my-okhttp` library gave `library "my-okhttp"
  (com.squareup.okhttp3:okhttp) … is already in master's gradle/libs.versions.toml as "okhttp.core". Edit …: remove it
  and use libs.okhttp.core.` Alongside `:app:verifyBorrowedSources` (which still guards the borrowing allowlist) in
  the gates, and a step in `build_desktop.yml`. Note: that job is `continue-on-error: true` (the desktop port is
  experimental), so on a pull request both new steps report but do not block.

## Stage 3

- Merge of `master` `75966120e7`: no conflicts. `exh/md/utils/MdPreferredTitle.kt` (new, platform-neutral, used by the
  borrowed MangaDex files) added to the same `desktopCopy` group.
- **Updater re-sync:** `master`'s `GetApplicationRelease` takes no preference store and no longer throttles; Android
  checks on every cold start (`79c978898f`, mihonapp/mihon#3658). The desktop checker drops its own two-day throttle
  (`Check.Throttled`): every start checks, like Android. Kept: one version at a time through the interactor, the reuse
  of a fresh failure for 10 minutes (the start-up check and the scheduler's catch-up don't both contact GitHub), the
  three-day scheduled check, the per-OS / per-architecture installer choice and the RPM note. Tests rewritten to
  `master`'s behaviour; updater + scheduler tests 39, 0 failed. The desktop has no "What's new" screen, so the
  release-notes / "not found" path of `master`'s rewrite has no desktop counterpart to re-sync.
- **`buildSrc` paths** now point at `gradle/build-logic-multiplatform` (BUILDING.md, PLAN.md, IOS_CI.md,
  UPSTREAM_AUDIT.md, `build_ios_check.yml` path filters (`gradle/**` covers both build logics), and the comments in
  `core/preference`, `desktop/compose-compat`, `desktopApp`, `app-shared` scripts). Left as written on purpose: dated
  records (PROGRESS.md rows and notes, REVIEW_A4.md, ATLAS_INSTRUCTIONS.md, IOS_OPTIONS.md's report of a past run,
  PLAN.md's finished step 0.2). CI_TEST_RELEASE.md and `build_desktop.yml` had none.
- **Retired patches (DECISION 028):** `app-release-odd-tag.patch` and `httppageloader-race.patch` deleted with their
  README sections; UPSTREAM_AUDIT.md 4.1 and 7.2 and HANDOVER.md's known gaps updated.
- `AGENTS.md`: `master`'s file plus one paragraph (the `multiplatform` branch, with the BUILDING.md pointer folded in).

## Gates (once at the end, `4681259c6a`, one run with `--continue`, BUILD SUCCESSFUL)

`spotlessCheck` (`master`'s, all modules + `:build-logic`), `:build-logic-multiplatform:spotlessCheck`,
`:build-logic-multiplatform:checkMultiplatformCatalog`, `:app:verifyBorrowedSources`, `:app:compileDebugKotlin`,
`:app:testReleaseUnitTest` (86 tests, 0 failed, 1 skipped), `:desktopApp:test` (650 tests, 0 failed, 1 skipped).
After the gates, same tree: the desktop tests of 9 library modules (`:core:common`, `:core:archive`, `:core-metadata`,
`:source-local`, `:source-js`, `:core:preference`, `:data`, `:desktop:android-compat`, `:desktop:extension-runtime`:
386 tests, 0 failed, 2 skipped) and `testReleaseUnitTest` of all modules (354 tests, 0 failed, 3 skipped).

## Review fixes (REVIEW_MERGE_EF838.md, "Response" at its end)

`origin/multiplatform` merged (`364de511e6`). Spotless on the four uncovered modules (`a579953b53`); one GitHub request
when the start-up check and the scheduler's catch-up meet (`9c95e344b6`, new test); catalog check fails on a renamed or
removed mirrored key (`5c14ec08be`); both build-logic checks in the blocking `build_logic_check.yml` (`6440326ca4`);
KDoc (`d5aa7a7da8`); synced-to headers (`9d26085505`); 7.2 hook list (`c30f256142`). Gates after them, one run:
`spotlessCheck` (25 tasks), `:build-logic-multiplatform:spotlessCheck`, `checkMultiplatformCatalog`, `:desktopApp:test`
(651 tests, 0 failed): BUILD SUCCESSFUL.

## ANSWER 031 local checks (Mac, tree `7dd6b14280` = this branch + `origin/multiplatform` `902be3300c`)

Data and temp folders of every run: new folders under `.git/forge/data/merge-031/` (the maintainer's data folder was
not touched).

- **iOS, as `build_ios_check.yml`:** `:source-js:compileKotlinIosArm64 :source-js:compileKotlinIosSimulatorArm64
  :source-js:compileTestKotlinIosArm64 :source-js:iosSimulatorArm64Test`: BUILD SUCCESSFUL, 176 tests, 0 failed,
  0 skipped. The WebKit step (the test binary as a simulator app, `KMK_WEBKIT_REQUIRED=1`, the workflow's script):
  26 of 26 (`WKWebViewHostWebViewTest` 18, `WebViewBridgeTest` 6, `IosJsSourceRuntimeWebViewTest` 2), wait status 0.
- **Packaged macOS app:** `:desktopApp:createDistributable` BUILD SUCCESSFUL. `--self-test` with real extensions:
  SELF-TEST PASSED, 15 lines OK (runtime, dex2jar fixture, TLS, charsets, locales, Skia text, SQLite, zstd, QuickJS,
  5 real extensions: Kagane 189 classes, MangaDex 152, Sleepy Translations 92, Weeb Central 68, Shonen Jump+ 128 with
  the GigaViewer page unscrambled). `--ui-smoke` through `desktop_ui_smoke.sh`: exit 0, UI-SMOKE PASSED, 13 of 13
  steps, 0 network attempts.
- **Not merge-related: the extension pins are stale.** `.github/desktop-test-extensions.txt` (same as on
  `origin/multiplatform`) pins `keiyoushi/extensions` commit `5240c2579e`, whose release files are gone ("PINNED FILE
  GONE", HTTP 404 for Kagane and MangaDex), so CI's `extension-check` fails the same way on `multiplatform` today. The
  run above used the list `desktop_test_extensions.sh pin` printed for the current head `93f0e7273d` (fetched and
  SHA-256-checked by the script), kept local, not committed: a re-pin is a reviewed commit of its own
  (CI_TEST_RELEASE.md). For its reviewer: Kagane keeps the file name `v1.6.42` with a new SHA-256.

## Left

0. Review findings still open: 5 (plugin instead of the unmarked import), 6 (`presentation-core` Compose plugin
   notes, metrics / reports block), 7 (bundle check), 10 (move this file), 11 (send `Logging.kt` to `master`), and the
   review's "Not covered" list.

1. Not run locally: a packaged app built with `-Penable-updater` (the update check at start); the re-pin of the test
   extensions (above).
2. Review by the Reviewer role; then the push / pull request into `multiplatform` (Forge's call).
3. Android builds need `local.properties` (git-ignored) in the worktree for the SDK path.

## Check configuration

```bash
FORGE_GRADLE_DIR=<worktree> .git/forge/gradlew-locked integrator help -Dorg.gradle.configureondemand=false --max-workers=2
```

`master`'s `gradle.properties` turns on configure-on-demand, so plain `help` only configures the root project; with
the flag off all 26 projects evaluate (add `--info` and look for "Evaluating project").
