# Merge of `master` (`ef838f3420`) into `multiplatform`: state

Status: Upstream integrator — done: stage 1 (INSTRUCTION 029): build logic and catalogs; Gradle configures (all 26
projects evaluate) — left: the OWED hunks below, stages 2 to 4.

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

Build scripts (14): every `plugins {}` hunk resolved for real (`master`'s block + one `// KMK` `id("mihon.library.kmp")`
line). Hunks that took `master`'s side and whose real resolution is OWED:
- `app/build.gradle.kts`: our imports of `mihon.buildlogic.*` (`Config`, `getBuildTime`, `getCommitCount`,
  `getGitSha` now come from `master`'s `mihon.gradle`), and our `applyAppSourceBorrowing()` call (re-add, `// KMK`).
- `core-metadata/build.gradle.kts`, `domain/build.gradle.kts`: our split of the serialization / coroutines bundles
  (xmlutil core is Android-only; `coroutines-android` in `androidMain`), re-point to `libs.kotlinx.*` / `libs.xmlutil.*`.
- `core/archive/build.gradle.kts`, `core/common/build.gradle.kts`: Android-only AARs moved to `androidMain`
  (`libs.archive`, `libs.unifile`, `libs.preferencektx`, webkit); `projects.core.quickjs` instead of `libs.quickJs`.
- `i18n-kmk/build.gradle.kts`: took `master`'s `kotlin { android { … } }` + our `jvm("desktop")`; re-add
  `applyDefaultHierarchyTemplate()`, `commonMain` `api(libs.moko.core)` and the Android `res.srcDir`.
  `i18n/`, `i18n-sy/`: `master`'s block + `jvm("desktop")` (check against `master`'s new KMP Android DSL).
- `presentation-core/build.gradle.kts`: our Compose split (androidx in `androidMain`, `kmp.bundles.compose.multiplatform`
  in `desktopMain`).
- `source-api/build.gradle.kts`, `source-local/build.gradle.kts`: whole KMK plugin / source-set blocks (`jvmSharedMain`
  → `core:common`, desktop test data dir, unifile). These two use `master`'s new `kotlin.multiplatform` plugin now;
  decide between it and `mihon.library.kmp`.

Kotlin sources (7), all `master`-owned, resolved to `master`'s version; our hooks OWED (re-apply or replace by the
preference-property refactor): `SourcePreferences.kt`, `MigrateSourceScreen.kt`, `SecureActivityDelegate.kt`,
`FeedScreenModel.kt`, `MigrateSourceScreenModel.kt`, `HttpPageLoader.kt`, `MigrationConfigScreen.kt`
(see `git diff 15610e67e4 7627795c10 -- <file>` for what ours had).

## Stage 2 must do

1. Resolve the OWED build-script hunks above (Gradle configures without them, but `:app` no longer borrows from
   `:app-shared`, Android-only AARs are back in common code of `core:*`, `source-api` / `source-local` lost their
   desktop target, `i18n-kmk` its source sets). Check that `master`'s `applyDefaultHierarchyTemplate()` (in its KMP
   plugin) and our `jvmShared` template combine as intended (`compileKotlinDesktop` of `:core:common` first).
2. Then the preference-property refactor until everything compiles, and the 7 Kotlin files above.
3. Spotless: `master`'s root `build.gradle.kts` runs `spotlessApply` / `spotlessCheck` of `gradle/build-logic` only;
   ours is not covered (needs a `// KMK` line in that `master`-owned file, or a spotless setup in our build run by CI:
   a question for the Architect).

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
