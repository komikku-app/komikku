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
