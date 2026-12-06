plugins {
    // Android + desktop (JVM), see gradle/build-logic-multiplatform mihon/buildlogic/KmpLibrary.kt.
    // Shared sources stay in src/commonMain/kotlin (compiled through `jvmSharedMain`).
    alias(mihonx.plugins.kotlin.multiplatform)
    id("mihon.library.kmp")
    alias(mihonx.plugins.spotless)
}

android {
    namespace = "tachiyomi.core.preference"
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi")
    }

    sourceSets {
        named("desktopMain") {
            dependencies {
                implementation(libs.kotlinx.serialization.json)
            }
        }
        named("desktopTest") {
            dependencies {
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.bundles.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
