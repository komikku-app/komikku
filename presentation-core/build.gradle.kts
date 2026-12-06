plugins {
    // KMK --> Android + desktop (JVM): master's KMP plugin + ours (gradle/build-logic-multiplatform, KmpLibrary.kt)
    // alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.kotlin.multiplatform)
    id("mihon.library.kmp.compose")
    // Compose compiler and Android buildFeatures come from mihon.library.kmp.compose; master's compose plugin adds
    // androidx Compose to the top-level configurations, which are mirrored to the desktop target.
    // alias(mihonx.plugins.compose)
    // KMK <--

    alias(mihonx.plugins.spotless)
}

android {
    namespace = "tachiyomi.presentation.core"
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.animation.ExperimentalAnimationApi",
            "-opt-in=androidx.compose.animation.graphics.ExperimentalAnimationGraphicsApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=kotlinx.coroutines.FlowPreview",
        )
    }

    // KMK --> Compose per target ("BOM wins", PLAN.md D6): androidx coordinates under the Compose BOM on
    // Android, JetBrains Compose Multiplatform on desktop. Android-only APIs used by shared files
    // (`LocalContext`, `BackHandler`, `systemGestureExclusion`, `ViewConfiguration`) come from
    // :desktop:compose-compat / :desktop:android-compat on desktop.
    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.compose.foundation)
            implementation(libs.androidx.compose.material3)
            implementation(libs.androidx.compose.materialIcons)
            implementation(libs.androidx.compose.animation)
            implementation(libs.androidx.compose.animationGraphics)
            implementation(libs.androidx.compose.uiToolingPreview)
            implementation(libs.androidx.compose.uiUtil)

            implementation(libs.androidx.paging.runtime)
        }
        named("desktopMain") {
            dependencies {
                implementation(kmp.bundles.compose.multiplatform)
                implementation(projects.desktop.composeCompat)
            }
        }
    }
    // KMK <--
}

dependencies {
    api(projects.core.common)
    api(projects.i18n)
    // SY -->
    api(projects.i18nSy)
    // SY <--

    // KMK --> Compose libraries moved to kotlin.sourceSets (androidMain / desktopMain) above
    // Compose
    // implementation(libs.androidx.activity.compose)
    // implementation(libs.androidx.compose.foundation)
    // implementation(libs.androidx.compose.material3)
    // implementation(libs.androidx.compose.materialIcons)
    // implementation(libs.androidx.compose.animation)
    // implementation(libs.androidx.compose.animationGraphics)
    // KMK <--
    debugImplementation(libs.androidx.compose.uiTooling)
    // KMK -->
    // implementation(libs.androidx.compose.uiToolingPreview)
    // implementation(libs.androidx.compose.uiUtil)
    // implementation(libs.androidx.paging.runtime)
    // KMK <--
    implementation(libs.androidx.paging.compose)
    implementation(libs.kotlinx.collections.immutable)
}
