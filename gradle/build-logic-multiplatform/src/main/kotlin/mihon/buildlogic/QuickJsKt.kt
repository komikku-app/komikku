package mihon.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType
import java.util.zip.ZipFile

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
 * Guard: `testAndroidHostTest` fails before running unless exactly one entry of its classpath has quickjs-kt's
 * classes ([QUICKJS_KT_CLASS]), so a renamed configuration in a later Android Gradle plugin cannot silently undo the
 * swap again (both ship the same classes, and the tests would pass or fail by classpath order). It looks at the
 * classes, not at names: the AAR reaches a test classpath as a transformed jar named after the AAR file
 * (`…/transformed/quickjs-release-runtime.jar`, `…/quickjs-release/jars/classes.jar`), never after its module.
 */
fun Project.useQuickJsKtJvmInAndroidHostTests(configuration: String) {
    configurations.matching { config ->
        listOf("HostTestRuntimeClasspath", "UnitTestRuntimeClasspath").any(config.name::endsWith)
    }.configureEach {
        exclude(mapOf("group" to QUICKJS_KT_GROUP, "module" to QUICKJS_KT_ANDROID))
    }
    dependencies.add(configuration, kmpLibs.quickjs.kt.jvm)

    tasks.withType<Test>().matching { it.name == ANDROID_HOST_TEST_TASK }.configureEach {
        doFirst { checkSingleQuickJsKt(this as Test) }
    }
}

/** A class every quickjs-kt artifact (the JVM jar, the AAR's classes jar) contains. */
private const val QUICKJS_KT_CLASS = "com/dokar/quickjs/QuickJs.class"

private fun checkSingleQuickJsKt(test: Test) {
    val withQuickJsKt = test.classpath.files.filter { entry ->
        when {
            entry.isDirectory -> entry.resolve(QUICKJS_KT_CLASS).isFile
            entry.isFile && entry.name.endsWith(".jar") -> ZipFile(entry).use { it.getEntry(QUICKJS_KT_CLASS) != null }
            else -> false
        }
    }
    if (withQuickJsKt.size != 1) {
        throw GradleException(
            "${test.path}'s classpath must have quickjs-kt's classes exactly once (its JVM artifact, not the Android " +
                "AAR), but ${withQuickJsKt.size} entries have them: $withQuickJsKt",
        )
    }
}
