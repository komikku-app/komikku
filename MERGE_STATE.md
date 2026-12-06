# Merge of `master` (`ef838f3420`) into `multiplatform`: state

Status: Upstream integrator — done: stage 1 build logic and catalogs (INSTRUCTION 029) — left: Gradle configuration
of the module scripts, stages 2 to 4.

Branch `merge/master-ef838f3420`, from `origin/multiplatform` `7627795c10`, merged with `master` `ef838f3420`
(`--no-ff`). `master` has since moved to `cef457effa` (5 updater commits); merge those in stage 3 with the updater
re-sync.

## Done (stage 1)

- `buildSrc/` deleted (as on `master`). Our build logic moved to our own included build
  `gradle/build-logic-multiplatform/` (catalogs `libs`, `mihonx`, `kmp`), registered with one `// KMK` block in
  `settings.gradle.kts` (`pluginManagement.includeBuild`). It compiles on its own
  (`:build-logic-multiplatform:compileKotlin`).
  - Plugins (IDs kept so untouched modules keep their `plugins {}` lines): `mihon.library.kmp`
    (`PluginKmpLibrary`: applies `mihon.plugins.android.library` + `org.jetbrains.kotlin.multiplatform`, then
    `configureKmpLibrary()`) and `mihon.library.kmp.compose` (`PluginKmpCompose`: the above + `configureKmpCompose()`).
    A module lists `alias(mihonx.plugins.android.library)` first, then `id("mihon.library.kmp")`.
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

1. Get Gradle to configure: in every module script re-point the removed catalogs (`kotlinx.*` → `libs.kotlinx.*`,
   `androidx.*` → `libs.androidx.*`, `compose.*` → `libs.androidx.compose.*`; our moved entries `libs.X` → `kmp.X`),
   replace old plugin IDs (`id("mihon.library")`, `id("mihon.library.compose")`, `id("mihon.android.application…")`,
   `kotlin("…")`) by `master`'s `mihonx.plugins.*` / `libs.plugins.*`, and resolve the OWED hunks above. Untouched
   desktop-only scripts too: `app-shared`, `desktopApp`, `desktop/*`, `core/preference`, `core/quickjs`, `source-js`.
2. Then the preference-property refactor until everything compiles, and the 7 Kotlin files above.

## Stage 3 must update (`buildSrc` paths)

`docs/kmp-desktop/BUILDING.md`, `PLAN.md`, `IOS_OPTIONS.md`, `IOS_CI.md`, `UPSTREAM_AUDIT.md` (also record the new
`settings.gradle.kts` lines under "Changes to files owned by master"), `app-shared/borrowed-app-sources.gradle.kts`,
`app-shared/build.gradle.kts`, `desktopApp/build.gradle.kts`, `desktop/compose-compat/build.gradle.kts`,
`core/preference/build.gradle.kts`, `.github/workflows/build_ios_check.yml` (and check `build_desktop.yml`).
Also: delete `docs/kmp-desktop/android-fixes/app-release-odd-tag.patch` and its README section; `AGENTS.md` =
`master`'s + our `multiplatform` paragraph; updater re-sync; merge `cef457effa`.

## Check configuration

```bash
FORGE_GRADLE_DIR=<worktree> .git/forge/gradlew-locked integrator help --max-workers=2
```
