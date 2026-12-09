// KMK: the multiplatform (desktop / iOS) build logic, next to master's gradle/build-logic, which stays as master has it.
// Modules apply master's `mihonx.plugins.kotlin.multiplatform`, then `mihon.library.kmp` (or `.compose`) from here.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.samWithReceiver)
    alias(libs.plugins.spotless)
    `java-gradle-plugin`
}

// The same as master's gradle/build-logic/build.gradle.kts (Spotless and ktlint versions from master's catalog), so the
// two never disagree about formatting. Master's root spotlessCheck does not reach this build:
// ./gradlew :build-logic-multiplatform:spotlessCheck
val ktlintVersion = libs.ktlint.bom.get().version
val editorConfigFile = rootProject.file("../../.editorconfig")
spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(ktlintVersion).setEditorConfigPath(editorConfigFile)
        trimTrailingWhitespace()
        endWithNewline()
    }

    kotlinGradle {
        target("*.kts")
        ktlint(ktlintVersion).setEditorConfigPath(editorConfigFile)
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// The catalog check (ANSWER 030 item 3): our catalog may repeat a version master's catalogs have (a catalog cannot
// reference another's), but only marked `# = <catalog> <key>` (e.g. `# = libs okhttp`), only while master's catalog
// still has that key and only with master's value; and it never declares a library master's catalogs declare.
// ./gradlew :build-logic-multiplatform:checkMultiplatformCatalog (also part of this build's `check`)
val ourCatalog = "kmp" to "gradle/multiplatform.versions.toml"
val masterCatalogs = listOf(
    "libs" to "gradle/libs.versions.toml",
    "mihonx" to "gradle/mihon.versions.toml",
    "sylibs" to "gradle/sy.versions.toml",
)
val catalogProblems: List<String> = run {
    val catalogs = the<VersionCatalogsExtension>()
    fun VersionCatalog.versions() = versionAliases.associateWith { findVersion(it).get().displayName }
    fun VersionCatalog.modules() = libraryAliases.associateWith { findLibrary(it).get().get().module.toString() }

    // Gradle normalizes `-` and `_` in keys to `.`; name the key as it is written in our file
    val ourFile = rootProject.file("../../${ourCatalog.second}")
    val writtenKeys = ourFile.readLines()
        .mapNotNull { Regex("""^\s*([A-Za-z0-9_.-]+)\s*=""").find(it)?.groupValues?.get(1) }
        .associateBy { it.replace('-', '.').replace('_', '.') }
    fun written(alias: String) = writtenKeys[alias] ?: alias
    fun normalized(key: String) = key.replace('-', '.').replace('_', '.')

    // Our key (normalized) to the master catalog and key it mirrors
    val mirrors = ourFile.readLines()
        .mapNotNull { Regex("""^\s*([A-Za-z0-9_.-]+)\s*=.*#\s*=\s*(\w+)\s+([A-Za-z0-9_.-]+)""").find(it)?.groupValues }
        .associate { (_, key, catalog, masterKey) -> normalized(key) to (catalog to masterKey) }

    val ours = catalogs.named(ourCatalog.first)
    val ourVersions = ours.versions()
    val ourModules = ours.modules()
    val masterFiles = masterCatalogs.toMap()
    val mirrorProblems = ourVersions.mapNotNull { (alias, value) ->
        val (name, masterKey) = mirrors[alias] ?: return@mapNotNull null
        val file = masterFiles[name]
            ?: return@mapNotNull "version \"${written(alias)}\" in ${ourCatalog.second} is marked \"= $name\", " +
                "not one of master's catalogs (${masterFiles.keys.joinToString()}). Edit its mark."
        val masterValue = catalogs.named(name).versions()[normalized(masterKey)]
            ?: return@mapNotNull "version \"${written(alias)}\" in ${ourCatalog.second} mirrors \"$masterKey\" of " +
                "master's $file, which master renamed or removed. Edit ${ourCatalog.second}: mark the new key, or " +
                "remove the mark if the version is ours now."
        if (value == masterValue) return@mapNotNull null
        "version \"${written(alias)}\": \"$value\" in ${ourCatalog.second}, \"$masterValue\" in master's $file " +
            "(\"$masterKey\"). Edit ${ourCatalog.second} to master's value."
    }
    mirrorProblems + masterCatalogs.flatMap { (name, file) ->
        val master = catalogs.named(name)
        val masterVersions = master.versions()
        val masterModules = master.modules().entries.associate { (alias, module) -> module to alias }
        ourVersions.keys.filter { it in masterVersions && it !in mirrors }.map { alias ->
            "version \"${written(alias)}\" in ${ourCatalog.second} has the name of a version in master's $file but no " +
                "\"# = $name ${written(alias)}\" mark. Edit ${ourCatalog.second}: mark it (it must then have master's " +
                "value) or rename it."
        } + ourModules.mapNotNull { (alias, module) ->
            val masterAlias = masterModules[module] ?: return@mapNotNull null
            "library \"${written(alias)}\" ($module) in ${ourCatalog.second} is already in master's $file as " +
                "\"$masterAlias\". Edit ${ourCatalog.second}: remove it and use $name.$masterAlias."
        }
    }
}

val checkMultiplatformCatalog = tasks.register("checkMultiplatformCatalog") {
    group = "verification"
    description = "Checks gradle/multiplatform.versions.toml against master's catalogs."
    inputs.files((masterCatalogs + ourCatalog).map { rootProject.file("../../${it.second}") })
    val problems = catalogProblems
    doLast {
        check(problems.isEmpty()) {
            "The multiplatform catalog disagrees with master's catalogs:\n" + problems.joinToString("\n") { "- $it" }
        }
    }
}
tasks.named("check") { dependsOn(checkMultiplatformCatalog) }

dependencies {
    compileOnly(gradleKotlinDsl())
    compileOnly(libs.android.gradle)
    compileOnly(libs.kotlin.compose.compiler.gradle)
    compileOnly(libs.kotlin.gradle)

    // These allow us to reference the dependency catalogs inside our compiled plugins
    compileOnly(files(libs::class.java.superclass.protectionDomain.codeSource.location))
    compileOnly(files(kmp::class.java.superclass.protectionDomain.codeSource.location))
}

samWithReceiver {
    annotation("org.gradle.api.HasImplicitReceiver")
}

gradlePlugin {
    plugins {
        register("kmp-library") {
            id = "mihon.library.kmp"
            implementationClass = "mihon.buildlogic.PluginKmpLibrary"
        }
        register("kmp-compose") {
            id = "mihon.library.kmp.compose"
            implementationClass = "mihon.buildlogic.PluginKmpCompose"
        }
        register("kmp-helpers") {
            id = "mihon.library.kmp.helpers"
            implementationClass = "mihon.buildlogic.PluginKmpHelpers"
        }
    }
}
