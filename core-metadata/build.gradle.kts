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
    namespace = "tachiyomi.core.metadata"
}

// KMK --> xmlutil core: Android keeps `core-android` (adds Android's XML parser), desktop uses
// the JVM artifact (PROGRESS.md, 1.2 xmlutil).
kotlin {
    sourceSets {
        androidMain.dependencies {
            implementation(libs.xmlutil.core)
        }
        named("desktopMain") {
            dependencies {
                implementation(kmp.serialization.xml.core.jvm)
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

    // KMK --> bundle split: `xmlutil-core` is Android-only (see kotlin.sourceSets above)
    // implementation(libs.bundles.serialization)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.jsonOkio)
    implementation(libs.kotlinx.serialization.protobuf)
    implementation(libs.xmlutil.serialization)
    // KMK <--
}
