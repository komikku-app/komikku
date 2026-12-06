# Merge of `master` (`ef838f3420`) into `multiplatform`: state

Status: Upstream integrator — done: stage 1 (build logic and catalogs, Gradle configures); stage 2: compiles
(`:app-shared`, `:desktopApp` main and tests, `:app:compileDebugKotlin`), one Kotlin hierarchy everywhere, all 7
conflicted Kotlin files resolved, desktop and Android debug test suites green — left: ANSWER 030 items (2) and (3),
`testReleaseUnitTest`, stages 3 and 4.

Branch `merge/master-ef838f3420`, from `origin/multiplatform` `7627795c10`, merged with `master` `ef838f3420`
(`--no-ff`). `master` has since moved to `cef457effa` (5 updater commits); merge those in stage 3 with the updater
re-sync.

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
(`app`, `core:common`, `core:quickjs`, `domain`, `source-js`) 333 tests, 0 failed, 3 skipped. Not run yet:
`testReleaseUnitTest` (the CI gate; release variant not compiled yet).

## Stage 2 must do next

1. `testReleaseUnitTest` (or let CI run it).
2. ANSWER 030 (2) and (3): Spotless set-up inside `gradle/build-logic-multiplatform` (same ktlint rules / version as
   `master`'s, separate CI step and gate), and the catalog check (repeated versions equal to `master`'s, no library
   `master` already declares) in `verifyBorrowedSources`' place; the nine `master`-owned scripts on
   UPSTREAM_AUDIT.md's hook list.
3. Stage 3: merge `cef457effa` with the updater re-sync.
4. Android builds need `local.properties` (git-ignored) in the worktree for the SDK path.

## Stage 3 must update (`buildSrc` paths)

`docs/kmp-desktop/BUILDING.md`, `PLAN.md`, `IOS_OPTIONS.md`, `IOS_CI.md`, `UPSTREAM_AUDIT.md` (also record the new
`settings.gradle.kts` lines under "Changes to files owned by master"), `app-shared/borrowed-app-sources.gradle.kts`,
`app-shared/build.gradle.kts`, `desktopApp/build.gradle.kts`, `desktop/compose-compat/build.gradle.kts`,
`core/preference/build.gradle.kts`, `.github/workflows/build_ios_check.yml` (and check `build_desktop.yml`).
Also: delete `docs/kmp-desktop/android-fixes/app-release-odd-tag.patch` and its README section; `AGENTS.md` =
`master`'s + our `multiplatform` paragraph; updater re-sync; merge `cef457effa`.

## Check configuration

```bash
FORGE_GRADLE_DIR=<worktree> .git/forge/gradlew-locked integrator help -Dorg.gradle.configureondemand=false --max-workers=2
```

`master`'s `gradle.properties` turns on configure-on-demand, so plain `help` only configures the root project; with
the flag off all 26 projects evaluate (add `--info` and look for "Evaluating project").
