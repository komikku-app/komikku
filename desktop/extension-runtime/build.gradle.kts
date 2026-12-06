import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/*
 * KMK: `:desktop:extension-runtime` (docs/kmp-desktop/PLAN.md, D4 / Phase 5).
 *
 * Desktop-only JVM library that turns a Tachiyomi / Mihon extension APK into loaded `Source`s:
 * APK reading (zip, binary `AndroidManifest.xml`, `resources.arsc`), APK signing certificate
 * extraction and verification (v3.1 / v3 / v2 signing blocks, v1 JAR signatures), dex → jar
 * conversion with dex2jar (cached by APK SHA-256) and a child-first class loader whose parent shares
 * the host's compat / source-api / network classes with the extension. Also hosts the link-check
 * tool (step 5.3). Written from scratch for Komikku (Apache-2.0).
 *
 * Never a dependency of the Android app.
 */
plugins {
    alias(mihonx.plugins.spotless)
    kotlin("jvm")
    // Fixture builders (binary manifest / resource table writers, signed APKs, generated classes)
    // shared with the desktop app's extension manager tests.
    `java-test-fixtures`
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
    // `Source` / `SourceFactory` (desktop variant), which also brings core:common and the compat layer.
    api(projects.sourceApi)
    // dex → class files. Brings ASM (core from d2j-external, tree/util/commons from org.ow2.asm),
    // used by the link checker as well.
    implementation(kmp.dex2jar.translator)

    // Test fixtures: APKs are signed by apksig (an independent implementation of the schemes the
    // runtime verifies) with BouncyCastle-made certificates; classes are generated with ASM and dexed
    // with the AOSP dx that dex2jar bundles.
    testFixturesApi(kmp.apksig)
    testFixturesApi(kmp.bouncycastle.pkix)
    testFixturesImplementation(kmp.dex2jar.translator)

    testImplementation(libs.bundles.test)
    testImplementation(libs.kotlinx.coroutines.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // KMK: no AWT toolkit in the test JVM (on macOS a non-headless one shows a Dock icon and can take the focus)
    systemProperty("java.awt.headless", "true")
}

// Link check (step 5.3, docs/kmp-desktop/PROGRESS.md "Link check"): lists the classes / methods / fields
// that extension code references but the desktop host (compat layer, source-api, network stack, JDK)
// lacks. Takes local files only:
//   ./gradlew :desktop:extension-runtime:linkCheck --args="path/to/extension.apk path/to/dir --output=build/linkcheck.txt"
tasks.register<JavaExec>("linkCheck") {
    group = "verification"
    description = "Reports android.* / androidx.* / … symbols that extension APKs or jars use but the desktop host lacks."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.komikku.desktop.extension.linkcheck.LinkCheckMainKt")
    workingDir = rootDir
}
