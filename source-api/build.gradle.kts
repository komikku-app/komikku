import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(mihonx.plugins.kotlin.multiplatform)
    // KMK --> Android + desktop (JVM), path preserving: shared sources stay in src/commonMain/kotlin
    // (compiled through `jvmSharedMain`), see gradle/build-logic-multiplatform KmpLibrary.kt.
    id("mihon.library.kmp")
    // KMK <--
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)

    id("com.github.ben-manes.versions")
}

kotlin {
    @Suppress("UnstableApiUsage")
    android {
        namespace = "eu.kanade.tachiyomi.source"
        optimization {
            consumerKeepRules.file("consumer-proguard.pro")
        }

        // TODO(antsy): Remove when https://youtrack.jetbrains.com/issue/KT-83319 is resolved
        withHostTest { }
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    dependencies {
        api(libs.kotlinx.serialization.json)
        api(libs.injekt)
        api(libs.rxJava)
        api(libs.jsoup)

        implementation(platform(libs.androidx.compose.bom))
        implementation(libs.androidx.compose.runtime)

        // SY -->
        api(projects.i18n)
        api(projects.i18nSy)
        api(libs.kotlin.reflect)
        // SY <--
    }

    sourceSets {
        // KMK --> core:common is shared (network, Context helpers, logging); on desktop it also
        // re-exports :desktop:android-compat (Application, SharedPreferences, Uri, androidx.preference).
        named("jvmSharedMain") {
            dependencies {
                api(projects.core.common)
            }
        }
        // KMK <--
        androidMain {
            dependencies {
                // KMK -->
                // implementation(projects.core.common)
                // KMK <--
                api(libs.androidx.preference)
            }
        }
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
}
