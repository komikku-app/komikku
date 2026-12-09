# Merge of `master` (`fe08057440`) into `multiplatform`: state

Status: Upstream integrator — done: point 1 (build logic on the Android KMP library plugin; every project configures)
— left: point 2 (Compose APIs in shared / borrowed files), the gates, the desktop tests.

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
   `withHostTest`). `testDebugUnitTest` and `testReleaseUnitTest` are registered as aliases of `testAndroidHostTest`, so
   CI's root `testReleaseUnitTest` still runs these modules' tests. `master`'s own KMP modules (`i18n*`,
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

Plugins: no BLOCKED. With Gradle 9.8.2 / Android plugin 9.4.1 every project configures with the versions we have:
Compose Multiplatform Gradle plugin 1.12.2, SQLDelight, moko-resources, Kotlin Multiplatform with the iOS targets,
aboutLibraries 15 (`master`'s).

## Gates

| Gate | Result |
|------|--------|
| `:build-logic-multiplatform:spotlessCheck` | green |
| `:build-logic-multiplatform:checkMultiplatformCatalog` | green |
| `spotlessCheck` | green |
| `:app:verifyBorrowedSources` | green (95 app files compiled by `:app-shared` only, 241 also copied for desktop) |
| `:app:compileDebugKotlin` | green; `presentation-core`'s `src/main/res` reaches its R class (795 symbols) and `app` compiles against `tachiyomi.presentation.core.R` |

## Open questions

- Point 1 item 3 (`debugImplementation`).
