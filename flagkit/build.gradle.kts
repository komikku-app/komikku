plugins {
    alias(mihonx.plugins.android.library)
    alias(mihonx.plugins.spotless)
}

android {
    namespace = "com.murgupluoglu.flagkit"
}

dependencies {
    implementation(projects.core.common)
}
