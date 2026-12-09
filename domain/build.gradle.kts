plugins {
    // KMK --> Android + desktop (JVM): master's KMP plugin + ours (gradle/build-logic-multiplatform, KmpLibrary.kt)
    // alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.kotlin.multiplatform)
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
            implementation(libs.xmlutil.core)
            implementation(libs.kotlinx.coroutines.android)
        }
        named("desktopMain") {
            dependencies {
                implementation(kmp.serialization.xml.core.jvm)
                // Version of the compileOnly `runtime-annotation` (`@Immutable`); on Android it comes
                // from consistent resolution with the runtime classpath.
                compileOnly(project.dependencies.platform(libs.androidx.compose.bom))
            }
        }
    }
    // KMK <--
}

dependencies {
    implementation(projects.sourceApi)
    implementation(projects.core.common)

    // KMK --> bundle split: `coroutines-android` (Android main dispatcher) is in androidMain
    // implementation(libs.bundles.kotlinx.coroutines)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.guava)
    // KMK <--
    // KMK --> bundle split: `xmlutil-core` is Android-only (see kotlin.sourceSets above)
    // implementation(libs.bundles.serialization)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.jsonOkio)
    implementation(libs.kotlinx.serialization.protobuf)
    implementation(libs.xmlutil.serialization)
    // KMK <--

    // KMK --> moved to androidMain (Android-only AAR)
    // implementation(libs.unifile)
    // KMK <--

    api(libs.sqldelight.androidxPaging)

    compileOnly(platform(libs.androidx.compose.bom))
    compileOnly(libs.androidx.compose.runtimeAnnotation)

    testImplementation(libs.bundles.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
