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
 * (docs/kmp-desktop/PLAN.md, D1). A module applies master's `mihonx.plugins.android.library` first, then this one,
 * in place of master's `kotlin("android")`; see [configureKmpLibrary] for the source set layout and how existing
 * `dependencies {}` blocks are handled.
 */
@Suppress("UNUSED")
class PluginKmpLibrary : Plugin<Project> {
    override fun apply(target: Project): Unit = with(target) {
        pluginManager.apply("mihon.plugins.android.library")
        pluginManager.apply(libs.plugins.kotlin.multiplatform.get().pluginId)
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
