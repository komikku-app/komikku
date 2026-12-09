package mihon.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType

private const val QUICKJS_KT_GROUP = "io.github.dokar3"
private const val QUICKJS_KT_ANDROID = "quickjs-kt-android"

/**
 * KMK: quickjs-kt's Android AAR carries natives for Android ABIs only, so the Android host unit tests of a module
 * that uses it get the JVM artifact (Linux / macOS / Windows natives) instead: the AAR is excluded from the host-test
 * runtime classpath (the Android KMP library plugin's `androidHostTestRuntimeClasspath`; `*UnitTestRuntimeClasspath`
 * for `com.android.library`) and the JVM jar is added to [configuration], the module's Android unit-test `runtimeOnly`
 * configuration. The host tests still compile against the AAR (`androidHostTestCompileClasspath`): the two ship the
 * same classes, and the JVM jar is runtime-only there.
 *
 * Guard: `testAndroidHostTest` fails before running when the AAR is on its classpath, so a renamed configuration in
 * a later Android Gradle plugin cannot silently undo the swap again (both ship the same classes, and the tests would
 * pass or fail by classpath order).
 */
fun Project.useQuickJsKtJvmInAndroidHostTests(configuration: String) {
    configurations.matching { config ->
        listOf("HostTestRuntimeClasspath", "UnitTestRuntimeClasspath").any(config.name::endsWith)
    }.configureEach {
        exclude(mapOf("group" to QUICKJS_KT_GROUP, "module" to QUICKJS_KT_ANDROID))
    }
    dependencies.add(configuration, kmpLibs.quickjs.kt.jvm)

    tasks.withType<Test>().matching { it.name == ANDROID_HOST_TEST_TASK }.configureEach {
        val test = this
        doFirst {
            val aar = test.classpath.files.filter { it.path.contains(QUICKJS_KT_ANDROID) }
            if (aar.isNotEmpty()) {
                throw GradleException("quickjs-kt's Android AAR is on ${test.path}'s classpath (the JVM artifact must replace it): $aar")
            }
        }
    }
}
