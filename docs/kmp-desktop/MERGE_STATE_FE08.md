# Merge of `master` (`fe08057440`) into `multiplatform`: state

Status: Upstream integrator — done: point 1 (build logic on the Android KMP library plugin), point 2 (missing APIs
listed; Compose Multiplatform 1.13.0 tried as an option, two commits), all seven gates green, Android host tests, app
unit tests and every desktop test green on 1.13.0 — left: the 1.13.0 decision, packaged-app smoke and iOS checks,
INSTRUCTION 033 points 3 and 5 (see "Left").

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
   result; no new hook. (Alternative, not taken: a `// KMK` hook in each of the six scripts moving `namespace` into
   `kotlin { android {} }`, plus a 7.2 entry.)
3. **Top-level dependency configurations.** `com.android.library` created `api`, `implementation`, `compileOnly`,
   `runtimeOnly`, `testImplementation`, `testCompileOnly`, `testRuntimeOnly`, `debugImplementation`; KMP with the new
   plugin creates none ("Configuration with name 'api' not found"). `master`'s scripts use them, so our plugin creates
   them (when absent) as plain dependency scopes; `mirrorDependencies` copies them to `jvmShared*` as before.
   `debugImplementation` (`presentation-core`: `libs.androidx.compose.uiTooling`) has no variant to go to: the new
   plugin builds one variant; the app adds ui-tooling to its own debug build (`app/build.gradle.kts`). It stays an
   unattached bucket. **Open question:** acceptable, or should it go to `androidMain` `runtimeOnly` (then it would also
   reach release builds of the app)?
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
   `testReleaseUnitTest` still runs these modules' tests. `master`'s own KMP modules (`i18n*`,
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

**Option tried (not decided, Forge / Architect decide):** Compose Multiplatform **1.13.0** with JetBrains material3
**1.13.0** (= androidx material3 `1.5.0`, exactly the BOM's; both on Maven Central). With them everything compiles:
`:presentation-core`, `:app-shared:compileKotlinDesktop`, `:desktopApp:compileKotlin`, no new warning, no file forked,
no source change in shared code. Two commits, both to drop if the decision goes the other way: `22c9953562`
(`gradle/multiplatform.versions.toml`: the two versions and the comment) and `f407dbab15` (Skiko 0.150.2 → 0.156.1,
the one Compose Multiplatform 1.13.0 brings, for `:desktop:android-compat`'s `skiko-awt`; Skiko 0.156 made
`FontStyle.weight` a `FontWeight` value class, so `DesktopFonts.kt` reads `.weight.value` in two places). Without the
Skiko bump, 5 desktop tests failed with `NoSuchMethodError` at `DesktopFonts.kt:71` (two Skikos on the classpath:
`DesktopSelfTestTest` 2, `NotificationSelfTestTest` 1, `TextInterceptorShapeTest` 2). The desktop tests below ran on
1.13.0 with Skiko 0.156.1. INSTRUCTION 033
point 2 also asks for the desktop smoke (packaged app `--self-test` / `--ui-smoke`) on the new release: not run here.

## Gates

| Gate | Result |
|------|--------|
| `:build-logic-multiplatform:spotlessCheck` | green |
| `:build-logic-multiplatform:checkMultiplatformCatalog` | green |
| `spotlessCheck` | green |
| `:app:verifyBorrowedSources` | green (95 app files compiled by `:app-shared` only, 241 also copied for desktop) |
| Android host tests through the alias (`:domain`, `:core:common`, `:core:quickjs`, `:source-js`, `:core-metadata`, `:core:preference`, `:app-shared`, `:source-api` `testReleaseUnitTest`) | green: `domain` 122, `core:common` 3, `core:quickjs` 38 (2 skipped), `source-js` 105; 0 failed (the others have no Android tests) |
| `:data:desktopTest --tests '*DesktopDatabaseTransactionsTest'` (CMP 1.13.0) | green, 1 test |
| `:app-shared:compileKotlinDesktop` (CMP 1.13.0) | green |
| `:desktopApp:compileKotlin` (CMP 1.13.0) | green (on 1.12.2: fails in `:presentation-core:compileKotlinDesktop`, point 2) |
| `:desktopApp:test` (CMP 1.13.0, Skiko 0.156.1) | 652 tests, 0 failed, 1 skipped |
| desktop tests of `:core:common` 19, `:core:archive` 9, `:core-metadata` 2, `:source-local` 2, `:source-js` 154, `:core:preference` 22, `:data` 7, `:desktop:android-compat` 133, `:desktop:extension-runtime` 39 | 387 tests, 0 failed, 2 skipped |
| `:app:testDebugUnitTest` (`master`'s, incl. its new `SearchScreenModelTest` on our hooked `SearchScreenModel`) | 96 tests, 0 failed, 1 skipped |
| iOS, as `build_ios_check.yml` (Gradle part): `:source-js:compileKotlinIosArm64 :source-js:compileKotlinIosSimulatorArm64 :source-js:compileTestKotlinIosArm64 :source-js:iosSimulatorArm64Test` | green, 176 tests, 0 failed (the WebKit simulator-app step not run) |
| `:app:compileDebugKotlin` | green; `presentation-core`'s `src/main/res` reaches its R class (795 symbols) and `app` compiles against `tachiyomi.presentation.core.R` |

## Left

- The decision on Compose Multiplatform 1.13.0 (point 2 above); with it: the packaged macOS app `--self-test` /
  `--ui-smoke` and the iOS WebKit step (INSTRUCTION 033 point 6; the iOS Gradle part is green, see "Gates").
- INSTRUCTION 033 point 3: the desktop-only copies with a "synced to" header (`AppBar.kt`'s desktop counterpart in
  `app-shared/src/desktopMain`, the password dialogs, the reader's page slider, the source search box) are not
  re-synced to `master`'s state-based text fields / `SliderState` yet; point 5 (`preview` → `nightly` in our workflows
  and docs) not done.
- Checked, nothing to do: `compileJvmSharedMainKotlinMetadata` is listed in the `mihon.library.kmp` modules but
  KGP skips it (`SKIPPED`: a source set shared only by JVM-like targets has no metadata compilation).

## Open questions

- Point 1 item 2: registering the Android target as the project extension `android`, so `master`'s six scripts keep
  their top-level `android { namespace }` unchanged. Acceptable as build logic, or should it be a `// KMK` hook in each
  script (`kotlin { android { namespace } }`) on UPSTREAM_AUDIT.md 7.2?
- Point 1 item 3 (`debugImplementation`).
