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
    namespace = "mihon.core.archive"
}

// KMK --> Android reads / writes archives with libarchive (JNI); desktop implements the same API on
// zip4j, junrar, commons-compress and xz (src/desktopMain).
kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.archive)
            implementation(libs.unifile)
        }
        named("desktopMain") {
            dependencies {
                implementation(kmp.bundles.archive.desktop)
            }
        }
        named("desktopTest") {
            dependencies {
                implementation(libs.bundles.test)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}

// Desktop tests keep the CBZ key and preferences under build/, not in the user's data dir.
tasks.named<Test>("desktopTest") {
    systemProperty("komikku.dataDir", layout.buildDirectory.dir("tmp/test-data").get().asFile.absolutePath)
}
// KMK <--

dependencies {
    implementation(libs.jsoup)
    // KMK --> moved to androidMain (Android-only AARs)
    // implementation(libs.archive)
    // implementation(libs.unifile)
    // KMK <--
    // KMK -->
    implementation(projects.core.common)
    implementation(libs.injekt)
    // KMK <--
}
