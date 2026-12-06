plugins {
    alias(mihonx.plugins.android.library)
    // KMK --> Android + desktop (JVM), path preserving (gradle/build-logic-multiplatform, KmpLibrary.kt)
    id("mihon.library.kmp")
    // KMK <--
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "tachiyomi.core.metadata"
}

// KMK --> xmlutil core: Android keeps `core-android` (adds Android's XML parser), desktop uses
// the JVM artifact (PROGRESS.md, 1.2 xmlutil).
kotlin {
    sourceSets {
        androidMain.dependencies {
            implementation(kotlinx.serialization.xml.core)
        }
        named("desktopMain") {
            dependencies {
                implementation(kotlinx.serialization.xml.core.jvm)
            }
        }
        // ComicInfo XML round trip on the JVM xmlutil artifact.
        named("desktopTest") {
            dependencies {
                implementation(libs.bundles.test)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}
// KMK <--

dependencies {
    implementation(projects.sourceApi)

    implementation(libs.bundles.serialization)
}
