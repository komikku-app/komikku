import mihon.gradle.Config
import mihon.gradle.getLatestCommitCount
import org.jetbrains.compose.ComposeExtension
import org.jetbrains.compose.ComposePlugin
import org.jetbrains.compose.desktop.DesktopExtension
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractCheckNativeDistributionRuntime
import org.jetbrains.compose.desktop.application.tasks.AbstractJvmToolOperationTask
import org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask
import org.jetbrains.compose.desktop.application.tasks.AbstractSuggestModulesTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(mihonx.plugins.spotless)
    kotlin("jvm")
    // Compose compiler plugin is already on the classpath (via the build logic); applied without a version.
    alias(libs.plugins.kotlin.compose.compiler)
    alias(kmp.plugins.compose.multiplatform)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    // Compose Desktop runtime for the host OS (Skiko native included); packaging per OS is handled
    // by `nativeDistributions` below.
    @Suppress("DEPRECATION")
    implementation(ComposePlugin.DesktopDependencies.currentOs)
    implementation(kmp.compose.multiplatform.material3)
    // Swing `Dispatchers.Main` (Compose Desktop brings it transitively; declared explicitly because shared
    // code relies on it: `launchUI`, `withUIContext`, Voyager `screenModelScope`).
    implementation(kmp.coroutines.swing)
    // Shared Kotlin Multiplatform modules that also target Android.
    implementation(projects.i18n)
    implementation(projects.i18nSy)
    implementation(projects.i18nKmk)
    implementation(projects.core.preference)
    // Shared non-UI stack: network, logging, i18n helpers (desktop variant + :desktop:android-compat).
    implementation(projects.core.common)
    // Domain + data layer (SQLDelight over the bundled SQLite driver), sources, local source.
    implementation(projects.sourceApi)
    implementation(projects.domain)
    implementation(projects.data)
    implementation(projects.sourceLocal)
    // Shared UI: presentation-core components, app theme, Voyager host, desktop Coil setup.
    implementation(projects.presentationCore)
    implementation(projects.appShared)
    // Extensions: APK reading, dex2jar conversion, class loading (Phase 5).
    implementation(projects.desktop.extensionRuntime)
    // Extensions use host-provided OkHttp modules like on Android (libs.bundles.okhttp): Keiyoushi's client adds
    // okhttp3.zstd.Zstd. Native zstd-kmp library inside the jar (macOS / Linux / Windows, x64 + arm64).
    implementation(libs.okhttp.zstd)
    // Mangayomi JavaScript sources: host + Mihon source adapter (PLAN.md 8, I3).
    implementation(projects.sourceJs)
    implementation(libs.kotlinx.serialization.json)
    // Borrowed backup / restore option lists (PersistentList)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.serialization.protobuf)
    implementation(libs.xmlutil.serialization)
    implementation(kmp.serialization.xml.core.jvm)
    // M2: the packaged app's self-test (`--self-test`) opens the bundled SQLite driver and the QuickJS engine that
    // extensions use directly (both are on the runtime class path already, through :data and :core:common)
    implementation(libs.androidx.sqlite.bundled)
    implementation(projects.core.quickjs)

    testImplementation(libs.bundles.test)
    testImplementation(kmp.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(kmp.compose.multiplatform.ui.test)
    // Fixture extension APKs (generated, signed with test keys) for the extension manager tests.
    testImplementation(testFixtures(projects.desktop.extensionRuntime))
    // The font the compat layer's tests generate (TextInterceptorShapeTest: an extension's downloaded font).
    testImplementation(testFixtures(projects.desktop.androidCompat))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // KMK -->
    // No AWT toolkit in the test JVM: on macOS a non-headless one shows a Dock icon and can take the focus. The UI tests
    // (`runComposeUiTest`) render offscreen and need no window; the tray, the file dialogs and the browser are replaced
    // or guarded in tests (TestIsolation), and the app code asks `GraphicsEnvironment.isHeadless()` for them.
    systemProperty("java.awt.headless", "true")
    // KMK <--
    // Injekt is process-global: every test class that boots `DesktopInjekt` gets its own JVM.
    forkEvery = 1
    // Keep tests out of the user's real data dir (preferences, cookies, caches).
    val testDataDir = layout.buildDirectory.dir("tmp/test-data").get().asFile
    systemProperty("komikku.dataDir", testDataDir.absolutePath)
    doFirst { testDataDir.deleteRecursively() }
}

/*
 * :desktop:android-compat compiles against `skiko-awt` from our catalog (`kmp.skiko.awt`), while the app runs with the
 * Skiko Compose Multiplatform asks for: they must be the same version, or code compiled against one Skiko API runs
 * against another (`NoSuchMethodError` at run time only, as with Compose Multiplatform 1.13.0 and Skiko 0.150.2).
 * Fails when any module of the app's runtime classpath requests another `skiko-awt` version; run before the tests.
 */
val checkSkikoVersion = tasks.register("checkSkikoVersion") {
    group = "verification"
    description = "Checks that kmp.skiko.awt is the Skiko version Compose Multiplatform requests."
    val pinned = kmp.skiko.awt.get().version
    val requested = configurations.named("runtimeClasspath").map { runtime ->
        runtime.incoming.resolutionResult.allDependencies
            .mapNotNull { (it.requested as? ModuleComponentSelector) }
            .filter { it.group == "org.jetbrains.skiko" && it.module == "skiko-awt" }
            .map { it.version }
            .toSet()
    }
    doLast {
        val versions = requested.get()
        check(versions.isNotEmpty() && versions.all { it == pinned }) {
            "skiko-awt $pinned (gradle/multiplatform.versions.toml) differs from what the app's runtime requests: $versions"
        }
    }
}
tasks.named("check") { dependsOn(checkSkikoVersion) }
tasks.named<Test>("test") { dependsOn(checkSkikoVersion) }

/*
 * M2: the JDK modules of the packaged app's runtime, one per line in runtime-modules.txt (`#` comments). The first Mac
 * test build lacked jdk.zipfs, so dex2jar could not write the converted jar of any APK extension; the full JDK of
 * `run` and the tests hid it.
 */
val runtimeModulesFile: File = project.file("runtime-modules.txt")
val desktopRuntimeModules: List<String> = runtimeModulesFile.readLines()
    .map { it.substringBefore('#').trim() }
    .filter { it.isNotEmpty() }
    .also { modules -> check(modules.toSet().size == modules.size) { "runtime-modules.txt lists a module twice" } }

// P17: the system tray icon (`DesktopTray.ICON_RESOURCE`) is the packaging icon, not a second copy in the sources
tasks.named<ProcessResources>("processResources") {
    from("icons/komikku.png") { into("app/komikku/desktop") }
    // M2: the bundled runtime's module list, which the packaged app's `--self-test` checks the runtime against
    from(runtimeModulesFile) { into("app/komikku/desktop/selftest") }
}

// Extension link check against the desktop app's class path, the host extensions actually run on (BUILDING.md
// "Extension link check"); `--create-sources` needs it (the app's Injekt graph). Arguments go to `LinkCheckMain`:
//   ./gradlew :desktopApp:extensionLinkCheck --args="--index=<url> --all-checks --output=build/linkcheck.txt"
tasks.register<JavaExec>("extensionLinkCheck") {
    group = "verification"
    description = "Link check (and optionally verification / source creation) of extension APKs or a whole extension store index."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.komikku.desktop.extension.linkcheck.LinkCheckMainKt")
    workingDir = rootDir
}

/*
 * Version: the Android app's `versionName` / `versionCode` in app/build.gradle.kts are the single source of truth
 * (read here, not duplicated). jpackage needs MAJOR[.MINOR[.BUILD]] numbers (MSI: MAJOR, MINOR <= 255,
 * BUILD <= 65535; DMG: MAJOR > 0), which Komikku's `x.y.z` names satisfy.
 */
val appBuildFile = rootProject.file("app/build.gradle.kts").readText()
val appVersionName: String = Regex("""versionName\s*=\s*"([^"]+)"""").find(appBuildFile)?.groupValues?.get(1)
    ?: error("versionName not found in app/build.gradle.kts")
val appVersionCode: Int = Regex("""versionCode\s*=\s*(\d+)""").find(appBuildFile)?.groupValues?.get(1)?.toInt()
    ?: error("versionCode not found in app/build.gradle.kts")
val packageVersionName: String = appVersionName.substringBefore('-').also {
    require(Regex("""\d+(\.\d+){0,2}""").matches(it)) { "versionName $it is not a jpackage version (x[.y[.z]])" }
}

// The version the release assets are named with (`build_desktop.yml`, P9): the full Android `versionName`, printed as
// one marked line `desktopVersionName=<versionName>` that the workflow extracts. The packages use only the part before
// a `-` suffix (`packageVersionName`); desktop releases do not support suffixes, so the workflow refuses a suffixed
// name before it builds (review fixes P9).
tasks.register("printVersionName") {
    group = "help"
    description = "Prints the Android versionName as desktopVersionName=<versionName> (packages use it without a suffix)."
    val version = appVersionName
    doLast { println("desktopVersionName=$version") }
}

/*
 * Signing hooks (P9, BUILDING.md "Signing"): off unless set, so a build without them is exactly the unsigned one. Each
 * setting is a Gradle property (`-Pkomikku.desktop.<name>=…`, or ~/.gradle/gradle.properties) or an environment
 * variable (CI: from repository secrets); blank = not set. Values are never printed.
 *
 * - macOS signing (Compose `macOS.signing`): the Developer ID Application identity, optionally the keychain that
 *   holds it (CI imports the certificate into a temporary one).
 * - macOS notarization (Compose `macOS.notarization`, task `notarizeDmg`): Apple ID, app-specific password and team
 *   ID, all three or none; only together with signing.
 * - Windows: the Compose plugin has no signing configuration; `build_desktop.yml` signs the MSI / EXE with signtool
 *   after packaging when its secrets are set.
 */
fun desktopSetting(property: String, environment: String): String? =
    (providers.gradleProperty(property).orNull ?: providers.environmentVariable(environment).orNull)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

val macSigningIdentity = desktopSetting("komikku.desktop.macSigningIdentity", "KOMIKKU_MAC_SIGNING_IDENTITY")
val macSigningKeychain = desktopSetting("komikku.desktop.macSigningKeychain", "KOMIKKU_MAC_SIGNING_KEYCHAIN")
val macNotarizationAppleId = desktopSetting("komikku.desktop.macNotarizationAppleId", "KOMIKKU_MAC_NOTARIZATION_APPLE_ID")
val macNotarizationPassword = desktopSetting("komikku.desktop.macNotarizationPassword", "KOMIKKU_MAC_NOTARIZATION_PASSWORD")
val macNotarizationTeamId = desktopSetting("komikku.desktop.macNotarizationTeamId", "KOMIKKU_MAC_NOTARIZATION_TEAM_ID")
val macNotarizationSettings = listOf(macNotarizationAppleId, macNotarizationPassword, macNotarizationTeamId)
check(macNotarizationSettings.all { it == null } || macNotarizationSettings.all { it != null }) {
    "macOS notarization needs all of KOMIKKU_MAC_NOTARIZATION_APPLE_ID, _PASSWORD and _TEAM_ID (or the " +
        "komikku.desktop.macNotarization* Gradle properties), or none of them"
}
check(macNotarizationAppleId == null || macSigningIdentity != null) {
    "macOS notarization needs signing: set KOMIKKU_MAC_SIGNING_IDENTITY (or komikku.desktop.macSigningIdentity) too"
}

/*
 * The commit count of a preview build (`-Pdesktop-preview`), compared with the `r<N>` preview release tags. A shallow
 * clone counts only its own commits (1 with CI's default checkout depth), which would make every release look newer, so
 * the build fails instead of packaging a preview that offers every release as an update.
 */
fun previewCommitCount(): Int {
    val shallow = providers.exec {
        commandLine("git", "rev-parse", "--is-shallow-repository")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
    check(shallow != "true") {
        "-Pdesktop-preview needs the full Git history for the commit count, but this clone is shallow " +
            "(git fetch --unshallow, or actions/checkout with fetch-depth: 0)"
    }
    val count = runCatching { getLatestCommitCount().toInt() }.getOrNull()
    check(count != null && count > 0) {
        "-Pdesktop-preview needs the commit count (git rev-list --count HEAD), got ${count ?: "none"}: build from a Git clone"
    }
    return count
}

// The JetBrains Compose extension is accessed by type, not through the `compose` accessor.
extensions.configure<ComposeExtension> {
    extensions.configure<DesktopExtension> {
        application {
            mainClass = "app.komikku.desktop.MainKt"
            // Read by app-shared's desktop BuildConfig (About screen, backups); also applies to `run`.
            jvmArgs += listOf("-Dkomikku.version=$appVersionName", "-Dkomikku.versionCode=$appVersionCode")
            // App update check (P6, DesktopUpdaterConfig): off unless built with Android's `-Penable-updater`;
            // `-Pdesktop-preview` selects the preview channel (komikku-preview releases, compared by commit count).
            if (Config.enableUpdater) jvmArgs += "-Dkomikku.updater=true"
            if (project.hasProperty("desktop-preview")) {
                jvmArgs += listOf("-Dkomikku.preview=true", "-Dkomikku.commitCount=${previewCommitCount()}")
            }

            // Packaging (Phase 9). How to build / what is not validated: docs/kmp-desktop/BUILDING.md.
            nativeDistributions {
                // No TargetFormat.AppImage (M1, first CI run): its `packageAppImage` writes the same directory as
                // `createDistributable` (binaries/main/app), which the DMG / DEB / RPM tasks read, and Gradle refuses
                // to run them together. The app image directory (packed as the Linux .tar.gz) is
                // `createDistributable`'s output.
                targetFormats(
                    TargetFormat.Msi,
                    TargetFormat.Exe,
                    TargetFormat.Dmg,
                    TargetFormat.Deb,
                    TargetFormat.Rpm,
                )
                packageName = "Komikku"
                packageVersion = packageVersionName
                description = "Manga reader for Android and desktop, based on Mihon and TachiyomiSY"
                vendor = "Komikku"
                copyright = "Copyright (C) Komikku contributors. Licensed under the Apache License 2.0."
                licenseFile.set(rootProject.file("LICENSE"))

                /*
                 * JDK modules of the bundled runtime (jlink): the list in runtime-modules.txt (M2; why each one is
                 * there is noted in the file). Static dependencies from jdeps (`./gradlew :desktopApp:suggestRuntimeModules`
                 * plus a per-jar pass) are a small part of it; the rest is what code loaded at run time needs and jdeps
                 * cannot see (service loaders, reflection, extensions). The packaged app's `--self-test` (run by
                 * build_desktop.yml) checks the built runtime against the same file.
                 */
                modules(*desktopRuntimeModules.toTypedArray())

                // Generated from the Android launcher icon (desktopApp/icons/generate_icons.py).
                linux {
                    packageName = "komikku"
                    iconFile.set(project.file("icons/komikku.png"))
                    // jpackage: the menu group becomes the `.desktop` file's Categories (freedesktop.org main +
                    // additional categories); the app category is the DEB Section / RPM Group.
                    menuGroup = "Graphics;Viewer;"
                    appCategory = "graphics"
                    shortcut = true
                    debPackageVersion = packageVersionName
                    rpmPackageVersion = packageVersionName
                    rpmLicenseType = "ASL 2.0"
                }
                windows {
                    iconFile.set(project.file("icons/komikku.ico"))
                    menuGroup = "Komikku"
                    // Fixed so that newer MSI packages upgrade older installs; never change it.
                    upgradeUuid = "4b3008ca-6650-44e4-a404-1adb723fb2ef"
                    shortcut = true
                    menu = true
                    dirChooser = true
                    perUserInstall = true
                    msiPackageVersion = packageVersionName
                    exePackageVersion = packageVersionName
                }
                macOS {
                    iconFile.set(project.file("icons/komikku.icns"))
                    bundleID = "app.komikku"
                    appCategory = "public.app-category.entertainment"
                    dockName = "Komikku"
                    packageVersion = packageVersionName
                    dmgPackageVersion = packageVersionName
                    // The OAuth trackers' redirect schemes (Android's TrackLoginActivity; MDList's tachiyomisy): macOS
                    // hands these addresses to the app as open-URL events (OAuthRedirectInbox)
                    infoPlist {
                        extraKeysRawXml = """
                            |  <key>CFBundleURLTypes</key>
                            |  <array>
                            |    <dict>
                            |      <key>CFBundleURLName</key>
                            |      <string>app.komikku.tracker-login</string>
                            |      <key>CFBundleURLSchemes</key>
                            |      <array>
                            |        <string>komikku</string>
                            |        <string>tachiyomisy</string>
                            |      </array>
                            |    </dict>
                            |  </array>
                        """.trimMargin()
                    }
                    // Signing / notarization only when their settings are there (see "Signing hooks" above).
                    if (macSigningIdentity != null) {
                        signing {
                            sign.set(true)
                            identity.set(macSigningIdentity)
                            if (macSigningKeychain != null) keychain.set(macSigningKeychain)
                        }
                    }
                    if (macNotarizationAppleId != null) {
                        notarization {
                            appleID.set(macNotarizationAppleId)
                            password.set(macNotarizationPassword)
                            teamID.set(macNotarizationTeamId)
                        }
                    }
                }
            }

            // Release build type (ProGuard) disabled initially: extensions are loaded reflectively and use
            // host classes (source-api, OkHttp, kotlinx, compat layer) that shrinking would remove or rename.
            // Enabling it needs keep rules for that whole shared surface (BUILDING.md).
            buildTypes.release.proguard {
                isEnabled.set(false)
            }
        }
    }
}

// KMK -->
/*
 * The JDK that jlink / jpackage build the packaged app's runtime from is the one in `.github/.java-version` (what CI
 * packages with), found through the Gradle toolchain (JAVA_HOME, the OS's JDK folders, SDKMAN, ...), not the JDK that
 * happens to run Gradle: a newer JDK's jmods lack modules the list in runtime-modules.txt names (`jdk.random` is gone
 * from JDK 27, jlink failed with "Module jdk.random not found") and would also change what the app ships. Resolved only
 * when a packaging task needs it, so builds that do not package work without that JDK installed.
 */
val runtimeJdkVersion: Int = rootProject.file(".github/.java-version").readText().trim().toInt()
val runtimeJdkLauncher = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(runtimeJdkVersion)) }
val runtimeJdkHelp = "Install a full JDK $runtimeJdkVersion (e.g. Temurin $runtimeJdkVersion; Gradle looks in JAVA_HOME, the " +
    "OS's JDK folders and SDKMAN, and may itself run on another JDK) and run Gradle again. See BUILDING.md, " +
    "\"Which JDK builds the runtime\"."
val runtimeJdkHome: Provider<String> = provider {
    val home = try {
        runtimeJdkLauncher.get().metadata.installationPath.asFile
    } catch (e: Exception) {
        throw GradleException(
            "The packaged app's runtime image needs a JDK $runtimeJdkVersion (.github/.java-version), and Gradle " +
                "found none. $runtimeJdkHelp Gradle said: ${e.cause?.message ?: e.message}",
        )
    }
    // jlink builds the image from the JDK's jmods: a JRE, or a JDK package without them (Debian / Ubuntu ship them
    // in openjdk-21-jmods), would only fail later with "Module java.base not found"
    val missing = listOf("bin/jlink", "bin/jpackage", "jmods/java.base.jmod").filterNot { path ->
        File(home, path).isFile || File(home, "$path.exe").isFile
    }
    if (missing.isNotEmpty()) {
        throw GradleException(
            "The JDK $runtimeJdkVersion that Gradle found for the packaged app's runtime image, $home, lacks " +
                "${missing.joinToString()} (a JRE, or a JDK package without its jmods). $runtimeJdkHelp",
        )
    }
    home.absolutePath
}

/**
 * Makes [task] run its jlink / jpackage / ProGuard tool with the runtime JDK and checks that, right before it runs: the
 * Compose plugin sets the JDK of these tasks itself (from `java.home`, in its own afterEvaluate), so a plugin upgrade
 * that moves that assignment behind ours would silently bring back Gradle's JDK. The task then fails instead.
 */
fun useRuntimeJdk(task: Task, jdkHome: Property<String>) {
    jdkHome.set(runtimeJdkHome)
    task.doFirst {
        val actual = jdkHome.get()
        val expected = runtimeJdkHome.get()
        if (actual != expected) {
            throw GradleException(
                "${task.path} would use the JDK at $actual, not the JDK $runtimeJdkVersion at $expected that " +
                    "desktopApp/build.gradle.kts sets: the Compose Gradle plugin's own setting won over it (a plugin " +
                    "upgrade changed the order?). Fix the override before packaging; see BUILDING.md, " +
                    "\"Which JDK builds the runtime\".",
            )
        }
    }
}
// After the Compose plugin has registered its tasks (it sets their JDK from `java.home` in afterEvaluate)
afterEvaluate {
    tasks.withType<AbstractJvmToolOperationTask>().configureEach { useRuntimeJdk(this, javaHome) }
    tasks.withType<AbstractSuggestModulesTask>().configureEach { useRuntimeJdk(this, javaHome) }
    tasks.withType<AbstractProguardTask>().configureEach { useRuntimeJdk(this, javaHome) }
    tasks.withType<AbstractCheckNativeDistributionRuntime>().configureEach { useRuntimeJdk(this, jdkHome) }
}
apply(from = "packaging/linux/deb-maintainer-scripts.gradle.kts")
apply(from = "packaging/windows/url-protocol.gradle.kts")
// KMK <--
