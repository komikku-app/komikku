// KMK: the multiplatform (desktop / iOS) build logic, next to master's gradle/build-logic, which stays as master has it.
// Modules apply master's `mihonx.plugins.android.library` first, then `mihon.library.kmp` (or `.compose`) from here.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.samWithReceiver)
    `java-gradle-plugin`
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
