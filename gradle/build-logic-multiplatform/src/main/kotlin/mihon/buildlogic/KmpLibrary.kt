package mihon.buildlogic

import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.artifacts.Dependency
import org.gradle.api.tasks.options.Option
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** Name of the desktop (JVM) target; its source sets are `desktopMain` / `desktopTest`. */
const val DESKTOP_TARGET = "desktop"

/** Intermediate source set group shared by the Android and desktop targets. */
const val JVM_SHARED_GROUP = "jvmShared"

/**
 * KMK: path-preserving Kotlin Multiplatform setup for an Android library module (PLAN.md, D1),
 * applied by the `mihon.library.kmp` convention plugin on top of master's `mihon.plugins.kotlin.multiplatform`
 * (`mihonx.plugins.kotlin.multiplatform`), which applies `com.android.kotlin.multiplatform.library` (the Android
 * target, `kotlin { android {} }`) and the default hierarchy template.
 *
 * Targets: Android (from master's plugin) + `jvm("desktop")`. Source sets:
 *
 * ```
 * commonMain   (no sources: JDK APIs are not visible there and there is no non-JVM target)
 *   └ jvmSharedMain   <- src/main/java, src/main/kotlin, src/commonMain/kotlin (the module's
 *       │                existing source dirs, whichever exist) + src/jvmSharedMain/kotlin
 *       ├ androidMain <- src/androidMain/kotlin (Android-only files, same package)
 *       └ desktopMain <- src/desktopMain/kotlin (desktop counterparts)
 * commonTest
 *   └ jvmSharedTest   <- src/test/java, src/test/kotlin, src/commonTest/kotlin
 *       ├ androidHostTest <- src/androidHostTest/kotlin (Android host tests, `testAndroidHostTest`)
 *       └ desktopTest     <- src/desktopTest/kotlin
 * ```
 *
 * Android-only inputs stay where they are: `src/main/AndroidManifest.xml`, `src/main/res`,
 * `src/main/assets` and `src/main/resources` are added to the Android variant through the variant API (the Android
 * KMP library plugin itself only reads `src/androidMain`), `src/test/resources` to its host tests; Java resources from
 * `src/main/resources` / `src/test/resources` are also added to the desktop target. The shared sources are compiled exactly once per
 * target (through `jvmSharedMain` / `jvmSharedTest`), never also through `androidMain` / `androidHostTest`.
 * Only Kotlin sources are shared; `.java` files under `src/main/java` would not be compiled.
 *
 * Dependencies: what a module declares directly on the top-level `api`, `implementation`,
 * `compileOnly`, `runtimeOnly` and `test*` configurations is mirrored onto the matching
 * `jvmShared*` configuration, so an existing `dependencies {}` block keeps working for both targets
 * unchanged. Android-only libraries (AARs) must be declared through `androidMain` instead, e.g.
 * `kotlin { sourceSets { androidMain.dependencies { implementation(libs.unifile) } } }`; anything
 * left in the top-level block is also put on the desktop classpath and fails resolution there.
 * `debugImplementation` exists but goes nowhere (the Android KMP library plugin builds one variant; see
 * [addTopLevelDependencyConfigurations]); there are no other `debug*` / `release*` configurations.
 *
 * Visibility: code in `jvmSharedMain` cannot call declarations from `androidMain` / `desktopMain`
 * of the same module (K2 enforces source set boundaries). A platform-split symbol used by shared
 * code of the same module needs `expect`/`actual` or an interface implemented per platform. Other
 * modules can use same-package `androidMain` + `desktopMain` declarations directly, because each
 * of their targets compiles against this module's platform artifact.
 *
 * IDE caveat: a source set shared by Android and JVM targets is a known Kotlin limitation in the
 * IDE (analysis goes through the Android target; desktop-incompatible API use in `jvmSharedMain`
 * may only show up when running `compileKotlinDesktop`). Gradle compiles each target correctly.
 */
internal fun Project.configureKmpLibrary() {
    val kmp = extensions.getByType<KotlinMultiplatformExtension>()

    val mainDirs = existingDirs("src/main/java", "src/main/kotlin", "src/commonMain/kotlin")
    val testDirs = existingDirs("src/test/java", "src/test/kotlin", "src/commonTest/kotlin")

    // The Android target comes from master's plugin (`com.android.kotlin.multiplatform.library`, `kotlin { android {} }`).
    val android = androidTarget()
    // Android host tests (`androidHostTest`, run by `testAndroidHostTest`) for a module with tests. Only then: a module
    // without them (`source-api`, `source-local`) calls `withHostTest {}` in its own script, and a second call fails.
    if (testDirs.isNotEmpty()) {
        android.withHostTest { }
    }
    exposeAndroidTargetAsProjectExtension(android)
    addTopLevelDependencyConfigurations()
    kmp.jvm(DESKTOP_TARGET)

    addJvmSharedGroup()
    addAndroidInputsFromSrcMain()
    addUnitTestTaskAliases()

    kmp.sourceSets.configureEach {
        when (name) {
            // Shared code is compiled through jvmShared{Main,Test} only, never a second time through the Android ones.
            "androidMain" -> kotlin.setSrcDirs(kotlin.srcDirs - mainDirs.toSet())
            ANDROID_HOST_TEST -> kotlin.setSrcDirs(kotlin.srcDirs - testDirs.toSet())
            "commonMain", "commonTest" -> kotlin.setSrcDirs(emptyList<Any>())
            "${JVM_SHARED_GROUP}Main" -> {
                kotlin.srcDirs(mainDirs)
                mirrorDependencies(
                    "api" to apiConfigurationName,
                    "implementation" to implementationConfigurationName,
                    "compileOnly" to compileOnlyConfigurationName,
                    "runtimeOnly" to runtimeOnlyConfigurationName,
                )
            }
            "${JVM_SHARED_GROUP}Test" -> {
                kotlin.srcDirs(testDirs)
                mirrorDependencies(
                    "testImplementation" to implementationConfigurationName,
                    "testCompileOnly" to compileOnlyConfigurationName,
                    "testRuntimeOnly" to runtimeOnlyConfigurationName,
                )
            }
            "${DESKTOP_TARGET}Main" -> resources.srcDir("src/main/resources")
            "${DESKTOP_TARGET}Test" -> resources.srcDir("src/test/resources")
        }
    }
}

/** Kotlin source set of the Android host tests (`withHostTest {}`) of `com.android.kotlin.multiplatform.library`. */
const val ANDROID_HOST_TEST = "androidHostTest"

/** The Android target master's `mihon.plugins.kotlin.multiplatform` creates (`kotlin { android {} }`). */
fun Project.androidTarget(): KotlinMultiplatformAndroidLibraryTarget =
    extensions.getByType<KotlinMultiplatformExtension>().targets.withType<KotlinMultiplatformAndroidLibraryTarget>().single()

/**
 * master's module scripts that we build with Kotlin Multiplatform keep their top-level `android { namespace = … }`
 * (written for `com.android.library`). The Android KMP library plugin configures that in `kotlin { android {} }` and
 * has no project-level `android`, so the target is also registered under that name: the scripts stay as master has
 * them.
 */
private fun Project.exposeAndroidTargetAsProjectExtension(android: KotlinMultiplatformAndroidLibraryTarget) {
    val existing = extensions.findByName("android")
    when {
        existing == null -> extensions.add(KotlinMultiplatformAndroidLibraryTarget::class.java, "android", android)
        existing !== android -> logger.warn(
            "KMK: $path already has an `android` extension (${existing.javaClass.name}), so the scripts' top-level " +
                "`android {}` configures that and not the Android KMP target (gradle/build-logic-multiplatform, KmpLibrary.kt)",
        )
    }
}

/**
 * master's module scripts declare their dependencies on the top-level configurations `com.android.library` created
 * (`api`, `implementation`, `testImplementation`, …). Kotlin Multiplatform with the Android KMP library plugin has
 * none, so they are created here as plain dependency buckets; [mirrorDependencies] copies them to `jvmShared*`.
 * `debugImplementation` (`presentation-core`: Compose ui-tooling for the IDE previews of a debug build) has no
 * variant to go to: the Android KMP library plugin builds one variant only, and the app adds ui-tooling to its own
 * debug build. It stays an unattached bucket, so the scripts keep master's line.
 */
private fun Project.addTopLevelDependencyConfigurations() {
    listOf(
        "api",
        "implementation",
        "compileOnly",
        "runtimeOnly",
        "testImplementation",
        "testCompileOnly",
        "testRuntimeOnly",
        "debugImplementation",
    ).filter { configurations.findByName(it) == null }
        .forEach { configurations.dependencyScope(it) }
}

/**
 * The Android KMP library plugin reads Android inputs from `src/androidMain` only (manifest, `res`, `assets`,
 * `resources`). A module's existing `src/main` ones are added to its single variant through the variant API, so they
 * stay where they are, and `src/test/resources` to its host tests; Android resources are switched on only for a module
 * that has `src/main/res`.
 */
private fun Project.addAndroidInputsFromSrcMain() {
    val manifest = file("src/main/AndroidManifest.xml").takeIf { it.isFile }
    val res = file("src/main/res").takeIf { it.isDirectory }
    val assets = file("src/main/assets").takeIf { it.isDirectory }
    val javaResources = file("src/main/resources").takeIf { it.isDirectory }
    val testResources = file("src/test/resources").takeIf { it.isDirectory }
    if (res != null) {
        androidTarget().androidResources { enable = true }
    }
    extensions.configure<KotlinMultiplatformAndroidComponentsExtension> {
        onVariants { variant ->
            manifest?.let { variant.sources.manifests.addStaticManifestFile(it.path) }
            res?.let { variant.sources.res?.addStaticSourceDirectory(it.path) }
            assets?.let { variant.sources.assets?.addStaticSourceDirectory(it.path) }
            javaResources?.let { variant.sources.resources?.addStaticSourceDirectory(it.path) }
            testResources?.let { dir -> variant.hostTests.values.forEach { it.sources.resources?.addStaticSourceDirectory(dir.path) } }
        }
    }
}

/**
 * `com.android.library` ran a module's Android unit tests with `testDebugUnitTest` / `testReleaseUnitTest` (CI's gate:
 * `testDebugUnitTest` from the root since master `fe08057440`, `testReleaseUnitTest` before); the Android KMP library
 * plugin has one variant and runs them with `testAndroidHostTest`. The two old names stay as aliases, so the root task
 * still reaches these modules' tests, and they take `--tests` like a test task (AGENTS.md's single-class recipe).
 */
fun Project.addUnitTestTaskAliases() {
    listOf("testDebugUnitTest", "testReleaseUnitTest").forEach { alias ->
        if (alias !in tasks.names) {
            tasks.register<AndroidHostTestAlias>(alias) {
                group = "verification"
                description = "Runs the Android host tests (alias of $ANDROID_HOST_TEST_TASK; takes --tests)."
                // Nothing in a module without host tests (no `withHostTest {}`), so the root task still works there.
                dependsOn(tasks.matching { it.name == ANDROID_HOST_TEST_TASK })
            }
        }
    }
}

/** The Android KMP library plugin's host-test task (`withHostTest {}`). */
internal const val ANDROID_HOST_TEST_TASK = "testAndroidHostTest"

/**
 * An alias of [ANDROID_HOST_TEST_TASK] ([addUnitTestTaskAliases]) that passes `--tests` on to it, so a filtered run
 * (`:domain:testDebugUnitTest --tests "*.ClassName"`) works as it did with `com.android.library`.
 */
abstract class AndroidHostTestAlias : DefaultTask() {
    @Option(option = "tests", description = "Sets test class or method name to be included (in testAndroidHostTest), '*' is supported.")
    fun setTestNameIncludePatterns(patterns: List<String>) {
        project.tasks.withType<Test>().matching { it.name == ANDROID_HOST_TEST_TASK }.configureEach {
            patterns.forEach(filter::includeTestsMatching)
        }
    }
}

/**
 * Adds every dependency declared directly on each `from` configuration to its `to` configuration.
 *
 * `extendsFrom` cannot be used: KGP makes the top-level Android configurations extend the
 * `androidMain*` ones, which would leak Android-only dependencies to desktop. The copy is lazy
 * (`addAllLater`) because version catalog dependencies are themselves added lazily and are not
 * seen by `configureEach` until the source collection is realized.
 */
private fun Project.mirrorDependencies(vararg mapping: Pair<String, String>) {
    mapping.forEach { (from, to) ->
        val source = configurations.getByName(from)
        configurations.getByName(to).dependencies.addAllLater(
            objects.listProperty(Dependency::class.java).value(provider { source.dependencies.toList() }),
        )
    }
}

private fun Project.existingDirs(vararg paths: String) = paths.map(::file).filter { it.isDirectory }

/**
 * KMK: one hierarchy (ATLAS_INSTRUCTIONS.md, ANSWER 030). master's KMP plugin applies the default template; this
 * extends it with the `jvmShared` group (Android + desktop) between `common` and the two targets, for main and test.
 * Needs the Android target and the [DESKTOP_TARGET] JVM target.
 */
fun Project.addJvmSharedGroup() {
    val kmp = extensions.getByType<KotlinMultiplatformExtension>()
    listOf("Main" to "androidMain", "Test" to ANDROID_HOST_TEST).forEach { (suffix, android) ->
        val jvmShared = kmp.sourceSets.maybeCreate("$JVM_SHARED_GROUP$suffix")
        jvmShared.dependsOn(kmp.sourceSets.getByName("common$suffix"))
        // `androidHostTest` only exists once the module calls `withHostTest {}`
        kmp.sourceSets.matching { it.name == android }.configureEach { dependsOn(jvmShared) }
        kmp.sourceSets.getByName("$DESKTOP_TARGET$suffix").dependsOn(jvmShared)
    }
}
