plugins {
    // KMK --> Android + desktop (JVM): master's KMP plugin + ours (gradle/build-logic-multiplatform, KmpLibrary.kt)
    // alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.kotlin.multiplatform)
    id("mihon.library.kmp")
    // KMK <--
    alias(mihonx.plugins.spotless)

    alias(libs.plugins.kotlin.serialization)

    id("com.github.ben-manes.versions")
}

android {
    namespace = "eu.kanade.tachiyomi.core.common"
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
            // KMK -->
            "-Xexpect-actual-classes",
            // KMK <--
        )
    }

    // KMK --> Android-only libraries (AARs); desktop gets the same FQNs from :desktop:android-compat.
    sourceSets {
        androidMain.dependencies {
            api(libs.androidx.preference)
            implementation(libs.androidx.webkit)

            implementation(libs.image.decoder)

            implementation(libs.unifile)
            implementation(libs.archive)

            // JavaScript engine: `app.cash.quickjs.QuickJs` comes from :core:quickjs (both targets, I2b)
            // implementation(libs.bundles.js.engine)

            // SY -->
            implementation(sylibs.xlog)
            implementation(sylibs.exifinterface)
            // SY <--
        }
        named("desktopMain") {
            dependencies {
                // Android API surface on desktop (Context, Uri, CookieManager, UniFile, xlog, …).
                // `api`: core:common's public API exposes these types to every desktop consumer.
                api(projects.desktop.androidCompat)
                // Desktop-only messages (the Cloudflare interceptor's, P7); Android's code uses MR / SYMR only.
                implementation(projects.i18nKmk)
            }
        }
    }
    // KMK <--
}

dependencies {
    implementation(projects.i18n)
    // SY -->
    implementation(projects.i18nSy)
    // SY <--

    // KMK --> Multiplatform preference abstraction (re-exported so existing
    // tachiyomi.core.common.preference.* imports keep resolving)
    api(projects.core.preference)
    // KMK <--

    api(libs.logcat)

    api(libs.rxJava)

    api(libs.okhttp.core)
    api(libs.okhttp.logging)
    api(libs.okhttp.brotli)
    api(libs.okhttp.dnsOverHttps)
    api(libs.okio)

    // KMK --> moved to androidMain (Android-only AARs)
    // implementation(libs.image.decoder)
    // implementation(libs.unifile)
    // implementation(libs.archive)
    // KMK <--

    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.serialization.jsonOkio)

    // KMK --> moved to androidMain (Android-only AARs)
    // api(libs.androidx.preference)
    // implementation(libs.androidx.webkit)
    // KMK <--

    implementation(libs.jsoup)

    // Sort
    implementation(libs.natural.comparator)

    // KMK --> JavaScript engine: `app.cash.quickjs.QuickJs` on quickjs-kt for Android and desktop (I2b),
    // replacing the zhanghai quickjs-android AAR (libs.quickJs)
    implementation(projects.core.quickjs)
    // KMK <--

    testImplementation(libs.bundles.test)
    testRuntimeOnly(libs.junit.platform.launcher)

    // SY -->
    // KMK --> moved to androidMain (Android-only AARs)
    // implementation(sylibs.xlog)
    // implementation(sylibs.exifinterface)
    // KMK <--
    // SY <--
}
