import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(mihonx.plugins.kotlin.multiplatform)
    // KMK --> Android + desktop (JVM) through the path-preserving convention plugin: src/commonMain/kotlin
    // is compiled through `jvmSharedMain`, src/androidMain/kotlin stays the Android source set (and is
    // also compiled for desktop, see `desktopMain` below). See gradle/build-logic-multiplatform KmpLibrary.kt.
    id("mihon.library.kmp")
    // KMK <--
    alias(mihonx.plugins.spotless)
}

kotlin {
    android {
        namespace = "tachiyomi.source.local"

        // TODO(antsy): Remove when https://youtrack.jetbrains.com/issue/KT-83319 is resolved
        withHostTest { }
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    dependencies {
        implementation(projects.sourceApi)
        api(projects.i18n)
        // SY -->
        api(projects.i18nSy)
        // SY <--

        // KMK --> moved to androidMain (Android-only AAR); desktop gets UniFile from
        // :desktop:android-compat through core:common
        // implementation(libs.unifile)
        // KMK <--
    }

    sourceSets {
        androidMain {
            dependencies {
                implementation(projects.core.archive)
                implementation(projects.core.common)
                implementation(projects.coreMetadata)

                // Move ChapterRecognition to separate module?
                implementation(projects.domain)

                implementation(libs.bundles.serialization)

                // KMK -->
                implementation(libs.unifile)
                // KMK <--
            }
        }
        // KMK --> desktop compiles the same platform files as Android (src/androidMain/kotlin: the
        // `actual` LocalCoverManager / LocalSourceFileSystem, LocalSource, OrderBy, epub metadata)
        // against the compat layer (Context, UniFile, AndroidXmlReader) and core:archive's desktop
        // API, plus desktop-only files from src/desktopMain/kotlin.
        named("desktopMain") {
            kotlin.srcDir("src/androidMain/kotlin")
            dependencies {
                implementation(projects.core.archive)
                implementation(projects.core.common)
                implementation(projects.coreMetadata)
                implementation(projects.domain)

                // `libs.bundles.serialization` minus the Android-only xmlutil core
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.serialization.jsonOkio)
                implementation(libs.kotlinx.serialization.protobuf)
                implementation(libs.xmlutil.serialization)
                implementation(kmp.serialization.xml.core.jvm)
            }
        }
        named("desktopTest") {
            dependencies {
                implementation(libs.bundles.test)
                implementation(libs.kotlinx.coroutines.test)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
        // KMK <--
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    compilerOptions {
        freeCompilerArgs.addAll(
            "-Xexpect-actual-classes",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

// KMK --> desktop tests keep their files under build/, not in the user's data dir.
tasks.named<Test>("desktopTest") {
    systemProperty("komikku.dataDir", layout.buildDirectory.dir("tmp/test-data").get().asFile.absolutePath)
}
// KMK <--
