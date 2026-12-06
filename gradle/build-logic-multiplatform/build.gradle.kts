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
// reference another's), but only with master's value; and it never declares a library master's catalogs declare.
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

    val ours = catalogs.named(ourCatalog.first)
    val ourVersions = ours.versions()
    val ourModules = ours.modules()
    masterCatalogs.flatMap { (name, file) ->
        val master = catalogs.named(name)
        val masterVersions = master.versions()
        val masterModules = master.modules().entries.associate { (alias, module) -> module to alias }
        ourVersions.mapNotNull { (alias, value) ->
            val masterValue = masterVersions[alias] ?: return@mapNotNull null
            if (value == masterValue) return@mapNotNull null
            "version \"${written(alias)}\": \"$value\" in ${ourCatalog.second}, \"$masterValue\" in master's $file. " +
                "Edit ${ourCatalog.second} to master's value."
        } + ourModules.mapNotNull { (alias, module) ->
            val masterAlias = masterModules[module] ?: return@mapNotNull null
            "library \"${written(alias)}\" ($module) in ${ourCatalog.second} is already in master's $file as " +
                "\"$masterAlias\". Edit ${ourCatalog.second}: remove it and use $name.$masterAlias."
        }
    }
}

val checkMultiplatformCatalog by tasks.registering {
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
