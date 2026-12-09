dependencyResolutionManagement {
    @Suppress("UnstableApiUsage")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../libs.versions.toml"))
        }
        create("mihonx") {
            from(files("../mihon.versions.toml"))
        }
        create("kmp") {
            from(files("../multiplatform.versions.toml"))
        }
        // Only for the catalog check (build.gradle.kts): it compares `kmp` with all three of master's catalogs
        create("sylibs") {
            from(files("../sy.versions.toml"))
        }
    }
}

rootProject.name = "build-logic-multiplatform"
