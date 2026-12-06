plugins {
    alias(mihonx.plugins.android.library)
    // KMK --> Android + desktop (JVM), path preserving (gradle/build-logic-multiplatform, KmpLibrary.kt)
    id("mihon.library.kmp")
    // KMK <--
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "tachiyomi.domain"
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi")
        // KMK -->
        freeCompilerArgs.add("-Xexpect-actual-classes")
        // KMK <--
    }

    // KMK --> Android-only libraries (AARs, Android main dispatcher) and the Android xmlutil core; desktop gets UniFile from
    // :desktop:android-compat (through core:common) and the JVM xmlutil core (PROGRESS.md, 1.2 xmlutil).
    sourceSets {
        androidMain.dependencies {
            implementation(libs.unifile)
            implementation(kotlinx.serialization.xml.core)
            implementation(kotlinx.coroutines.android)
        }
        named("desktopMain") {
            dependencies {
                implementation(kotlinx.serialization.xml.core.jvm)
                // Version of the compileOnly `runtime-annotation` (`@Immutable`); on Android it comes
                // from consistent resolution with the runtime classpath.
                compileOnly(project.dependencies.platform(compose.bom))
            }
        }
    }
    // KMK <--
}

dependencies {
    implementation(projects.sourceApi)
    implementation(projects.core.common)

    implementation(libs.bundles.kotlinx.coroutines)
    implementation(libs.bundles.serialization)

    // KMK --> moved to androidMain (Android-only AAR)
    // implementation(libs.unifile)
    // KMK <--

    api(libs.sqldelight.androidxPaging)

    compileOnly(libs.androidx.compose.runtimeAnnotation)

    testImplementation(libs.bundles.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
