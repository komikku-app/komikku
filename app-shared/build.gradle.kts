import mihon.buildlogic.applyAppSourceBorrowing

/*
 * KMK: `:app-shared` (docs/kmp-desktop/PLAN.md, D5). Android + desktop home of platform-neutral app
 * services and UI: new Komikku code lives in src/{main,androidMain,desktopMain}/kotlin, existing `app`
 * files are compiled from their upstream paths through the allowlist in borrowed-app-sources.gradle.kts
 * (`app` excludes the same files and depends on this module).
 */
plugins {
    alias(mihonx.plugins.kotlin.multiplatform)
    id("mihon.library.kmp.compose")
    alias(mihonx.plugins.spotless)
    // Borrowed @Serializable classes (download store / pending deleter / cache index, backups, trackers)
    alias(libs.plugins.kotlin.serialization)
}

// Compiles the `app` files listed in borrowed-app-sources.gradle.kts.
applyAppSourceBorrowing()

android {
    namespace = "app.komikku.shared"

    @Suppress("UnstableApiUsage")
    optimization {
        consumerKeepRules.file("consumer-rules.pro")
    }
}

kotlin {
    compilerOptions {
        // Same opt-ins as `app`, so borrowed files compile unchanged.
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            "-opt-in=androidx.compose.animation.graphics.ExperimentalAnimationGraphicsApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=coil3.annotation.ExperimentalCoilApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
            "-opt-in=kotlinx.coroutines.InternalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
            "-Xannotation-default-target=param-property",
        )
    }

    sourceSets {
        // Compose per target ("BOM wins", see gradle/build-logic-multiplatform mihon/buildlogic/KmpCompose.kt).
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.compose.foundation)
            implementation(libs.androidx.compose.material3)
            implementation(libs.androidx.compose.materialIcons)
            implementation(libs.androidx.compose.animation)
            implementation(libs.androidx.compose.animationGraphics)
            implementation(libs.androidx.compose.uiToolingPreview)
            implementation(libs.androidx.compose.uiUtil)

            // ThemeMode.kt (setAppCompatDelegateThemeMode)
            implementation(libs.androidx.appCompat)
        }
        named("desktopMain") {
            dependencies {
                api(kmp.bundles.compose.multiplatform)
                api(projects.desktop.composeCompat)

                // Image loading (covers) on desktop; Android keeps the app's Coil setup.
                api(libs.coil.core)
                api(libs.coil.compose)
                implementation(libs.coil.network.okhttp)

                // Borrowed ChapterCache (desktopCopy, reader page cache)
                implementation(libs.diskLruCache)

                // Borrowed migration list's smart search (P19)
                implementation(libs.stringSimilarity)

                // Borrowed Downloader (ComicInfo.xml) (8.1)
                implementation(libs.xmlutil.serialization)
                implementation(kmp.serialization.xml.core.jvm)

                // What the desktopCopy borrowed files reference (Android: `app` has these itself)
                api(projects.sourceLocal)
                api(projects.core.archive)
                api(projects.coreMetadata)
            }
        }
    }
}

dependencies {
    api(projects.i18n)
    api(projects.i18nSy)
    api(projects.i18nKmk)
    api(projects.core.common)
    api(projects.sourceApi)
    api(projects.domain)
    api(projects.data)
    api(projects.presentationCore)
    // Mangayomi JavaScript sources: the repository store (app.komikku.shared.jssource) and the source adapter.
    api(projects.sourceJs)

    api(libs.injekt)
    api(libs.materialKolor)
    api(libs.bundles.voyager)
    api(libs.composeMaterialMotion)
    implementation(libs.kotlinx.collections.immutable)
    // Borrowed backup models / decoder (8.2, shared) and DownloadCache index (8.1)
    implementation(libs.kotlinx.serialization.protobuf)

    testImplementation(libs.bundles.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
