# Merge of `master` (`ef838f3420`) into `multiplatform`: state

Status: Upstream integrator — done: stage 1 (INSTRUCTION 029): build logic and catalogs, Gradle configures (all 26
projects evaluate); stage 2 started: the owed build-script hunks are restored and the desktop targets of every module
below `:app-shared` compile — left: the preference-property refactor (`:app-shared` first), 6 Kotlin files,
stages 3 and 4.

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
  errors now); `source-js`: `@OptIn` on its hierarchy template. `source-api` and `source-local` are `master`'s whole
  file for now (OWED below).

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

Kotlin sources (7), all `master`-owned, resolved to `master`'s version; our hooks OWED (re-apply or replace by the
preference-property refactor): `SourcePreferences.kt`, `MigrateSourceScreen.kt`, `SecureActivityDelegate.kt`,
`FeedScreenModel.kt`, `MigrateSourceScreenModel.kt`, `HttpPageLoader.kt`, `MigrationConfigScreen.kt`
(see `git diff 15610e67e4 7627795c10 -- <file>` for what ours had).

## Stage 2 state

Kotlin hierarchy (ANSWER 030, one hierarchy): our plugin now EXTENDS the hierarchy `master`'s KMP plugin sets up
(`KmpLibrary.kt`): `master`'s plugin applies the default template; ours adds the `jvmShared{Main,Test}` source sets
between `common{Main,Test}` and the Android / desktop ones with explicit `dependsOn`, and no longer applies a second
template. Before this change (two templates) and after it, `:core:common` and `:source-api` (`--rerun-tasks`) show no
hierarchy warning, and nothing is suppressed. `:core:common` compiles on both targets with the shared files
(`compileKotlinDesktop`, `compileTestKotlinDesktop`, `compileDebugKotlinAndroid`). Still OWED: `:source-js` (not on
`mihon.library.kmp`; it has its own targets incl. iOS) calls `applyDefaultHierarchyTemplate { jvmShared }` on top of
`master`'s template in its own script; move it to the same `dependsOn` extension.

Desktop compiles that pass (`compileKotlinDesktop`): `:core:preference`, `:core:quickjs`, `:core:common`,
`:core:archive`, `:core-metadata`, `:source-api`, `:domain`, `:source-local`, `:presentation-core`, `:data`,
`:source-js` (plus `:desktop:android-compat`'s `compileKotlin`). `master`'s default hierarchy template and our
`jvmShared` one work together (`src/main` files of `:core:common` are in its desktop output).

First failure: `:app-shared:compileKotlinDesktop`, 197 errors (199 before `SourcePreferences.kt`'s hook was
re-applied), all from the preference-property refactor
(`prefs.x().get()` where `master` now has properties) and our dropped hooks: `LibraryFilterSort.kt` (desktop, 86),
borrowed `MigrationConfigScreenModel.kt` (36), `LibraryUpdateRunner.kt` (26), borrowed `FeedItems.kt` (18),
`GetPlatformExtensionsByType.kt` (12), `DesktopSourceExtensions.kt` (9), `ReaderProgress.kt` (6),
`MangayomiSourceStore.kt` (4). Borrowed `SourcePreferences.kt`: our hook (default languages without `LocaleHelper`)
re-applied on `master`'s property style; its 2 errors are gone.

## Stage 2 must do next

1. The preference-property refactor in `:app-shared` (list above), then `:desktopApp`, then the Android side
   (`:app:compileDebugKotlin`).
2. The other 6 Kotlin files above: re-apply our hooks on `master`'s new code (`SourcePreferences.kt` is done).
3. `:source-js`: the one-hierarchy change (see above).
4. ANSWER 030 (2) and (3): Spotless set-up inside `gradle/build-logic-multiplatform` (same ktlint rules / version as
   `master`'s, separate CI step and gate), and the catalog check (repeated versions equal to `master`'s, no library
   `master` already declares) in `verifyBorrowedSources`' place; the nine `master`-owned scripts on
   UPSTREAM_AUDIT.md's hook list; merge `cef457effa` with the updater re-sync.
5. Android builds need `local.properties` (git-ignored) in the worktree for the SDK path.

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
