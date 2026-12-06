// KMK -->
// import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
// KMK <--

plugins {
    alias(mihonx.plugins.kotlin.multiplatform)
    alias(mihonx.plugins.spotless)
}

kotlin {
    android {
        namespace = "tachiyomi.source.local"
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    @Suppress("UnstableApiUsage")
    dependencies {
        implementation(projects.sourceApi)
        api(projects.i18n)
        // SY -->
        api(projects.i18nSy)
        // SY <--

        implementation(libs.unifile)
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

                // `kotlinx.bundles.serialization` minus the Android-only xmlutil core
                implementation(kotlinx.serialization.json)
                implementation(kotlinx.serialization.json.okio)
                implementation(kotlinx.serialization.protobuf)
                implementation(kotlinx.serialization.xml)
                implementation(kotlinx.serialization.xml.core.jvm)
            }
        }
        named("desktopTest") {
            dependencies {
                implementation(libs.bundles.test)
                implementation(kotlinx.coroutines.test)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
        // KMK <--
    }

    // KMK --> `@OptIn` no longer needed (the plugin configures the targets)
    // @OptIn(ExperimentalKotlinGradlePluginApi::class)
    // KMK <--
    compilerOptions {
        freeCompilerArgs.addAll(
            "-Xexpect-actual-classes",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}
