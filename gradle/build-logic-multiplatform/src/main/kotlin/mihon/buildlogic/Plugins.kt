package mihon.buildlogic

import org.gradle.accessors.dm.LibrariesForKmp
import org.gradle.accessors.dm.LibrariesForLibs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.the

internal val Project.libs get() = the<LibrariesForLibs>()
internal val Project.kmpLibs get() = the<LibrariesForKmp>()

/**
 * KMK: Android library + desktop (JVM) Kotlin Multiplatform module, path preserving
 * (docs/kmp-desktop/PLAN.md, D1). A module applies master's `mihonx.plugins.kotlin.multiplatform` first, then this
 * one, in place of master's `mihonx.plugins.android.library`; see [configureKmpLibrary] for the source set layout and how existing
 * `dependencies {}` blocks are handled.
 */
@Suppress("UNUSED")
class PluginKmpLibrary : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        // master's Android library + Kotlin Multiplatform plugin; its `android.library` one applies `kotlin-android`
        pluginManager.apply("mihon.plugins.kotlin.multiplatform")
        configureKmpLibrary()
    }
}

/** KMK: [PluginKmpLibrary] + Compose (PLAN.md, D5 / D6); see [configureKmpCompose] for how Compose is resolved per target. */
@Suppress("UNUSED")
class PluginKmpCompose : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        pluginManager.apply(PluginKmpLibrary::class.java)
        configureKmpCompose()
    }
}

/** KMK: applies nothing; puts this build's helpers (e.g. [useQuickJsKtJvmInAndroidHostTests]) on a module's script classpath. */
@Suppress("UNUSED")
class PluginKmpHelpers : Plugin<Project> {
    override fun apply(target: Project) = Unit
}
