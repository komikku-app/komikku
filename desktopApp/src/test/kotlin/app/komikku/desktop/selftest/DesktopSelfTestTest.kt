package app.komikku.desktop.selftest

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * M2: the packaged app's self-test. Here it runs on the build JDK (where every module is there), so it checks that the
 * checks themselves work and that the bundled module list keeps what the app and its extensions need.
 */
class DesktopSelfTestTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `the module list keeps the modules the packaged app needs`() {
        val listed = DesktopSelfTest.parseModules(resourceText(DesktopSelfTest.MODULES_RESOURCE))
        // The first Mac test build lacked jdk.zipfs (dex2jar); the others are reached by service loaders / reflection
        listed shouldContainAll REQUIRED
        // Every standard java.* module, which an extension may use
        listed shouldContainAll ModuleLayer.boot().modules().map { it.name }.filter { it.startsWith("java.") }
        listed.toSet().size shouldBe listed.size
    }

    @Test
    fun `parses the module list format`() {
        DesktopSelfTest.parseModules("# comment\n\njava.base\n  jdk.zipfs  # why\n") shouldContainExactly
            listOf("java.base", "jdk.zipfs")
    }

    @Test
    fun `recognises the argument and its report file`() {
        DesktopSelfTest.isRequested(arrayOf()) shouldBe false
        DesktopSelfTest.isRequested(arrayOf("--self-testing")) shouldBe false
        DesktopSelfTest.isRequested(arrayOf("--self-test")) shouldBe true
        DesktopSelfTest.reportFile(arrayOf("--self-test")) shouldBe null
        DesktopSelfTest.reportFile(arrayOf("--self-test=/tmp/r.txt")) shouldBe File("/tmp/r.txt")
    }

    @Test
    fun `every check passes on the build JDK and the report says so`() {
        val report = File(dir, "out/report.txt")
        val outcomes = DesktopSelfTest.run()
        outcomes.filterNot { it.passed }.map { it.toString() } shouldBe emptyList()
        DesktopSelfTest.main(report) shouldBe 0
        val lines = report.readLines()
        lines.last() shouldBe DesktopSelfTest.PASSED
        lines.drop(1).dropLast(1).map { it.substringAfter(" ").substringBefore(":").trim() } shouldContainExactly
            DesktopSelfTest.checks.map { it.name }
        lines.first() shouldEndWith System.getProperty("os.arch")
    }

    /** ANSWER 023: the packaged runtime lays out and draws Latin and CJK text, and says which scripts it can draw. */
    @Test
    fun `the text drawing check lays out Latin and CJK and lists the scripts the fonts cover`() {
        val detail = DesktopSelfTest.textDrawing()
        detail shouldStartWith "Latin and CJK laid out in "
        detail shouldContain "Latin broken at its space"
        detail shouldContain "fonts for Latin"
        DesktopSelfTest.checks.map { it.name } shouldContain "text drawing (Skia paragraph)"
    }

    @Test
    fun `the report file has the stack trace of each failed check before the last line`() {
        val boom = IllegalStateException("boom")
        val outcomes = listOf(
            DesktopSelfTest.Outcome("zipfs", null, "ok"),
            DesktopSelfTest.Outcome("extension", boom, ""),
        )
        val lines = listOf("Komikku self-test, Java") + outcomes.map { it.toString() } + DesktopSelfTest.FAILED
        val text = DesktopSelfTest.reportText(lines, outcomes)
        val reportLines = text.lines().dropLastWhile { it.isEmpty() }
        reportLines.last() shouldBe DesktopSelfTest.FAILED
        reportLines.take(3) shouldContainExactly lines.dropLast(1)
        text shouldContain "Stack trace of extension:\njava.lang.IllegalStateException: boom\n\tat "
        text shouldContain DesktopSelfTestTest::class.java.name
        // Passing checks add nothing
        DesktopSelfTest.reportText(lines.take(2) + DesktopSelfTest.PASSED, outcomes.take(1)) shouldBe
            (lines.take(2) + DesktopSelfTest.PASSED).joinToString("\n", postfix = "\n")
    }

    @Test
    fun `the report file has one line separator also where the stack trace had Windows line ends`() {
        // Windows prints stack traces with \r\n (the windows-test job failed on the test above)
        val windowsTrace = object : IllegalStateException("boom") {
            override fun printStackTrace(s: java.io.PrintWriter) {
                s.print("java.lang.IllegalStateException: boom\r\n\tat a.B.c(B.kt:1)\r\n")
            }
        }
        val outcomes = listOf(DesktopSelfTest.Outcome("extension", windowsTrace, ""))
        val text = DesktopSelfTest.reportText(listOf("Komikku self-test, Java", "FAIL", DesktopSelfTest.FAILED), outcomes)
        text shouldBe "Komikku self-test, Java\nFAIL\nStack trace of extension:\njava.lang.IllegalStateException: boom\n" +
            "\tat a.B.c(B.kt:1)\n${DesktopSelfTest.FAILED}\n"
    }

    @Test
    fun `checks the extension APKs of a folder and verifies every class`() {
        DesktopSelfTest.extensionsDir(arrayOf("--self-test")) shouldBe null
        DesktopSelfTest.extensionsDir(arrayOf("--self-test", "--self-test-extensions=/tmp/x")) shouldBe File("/tmp/x")
        DesktopSelfTest.isRequested(arrayOf("--self-test-extensions=/tmp/x")) shouldBe false

        val apks = File(dir, "apks").apply { mkdirs() }
        File(apks, "fixture.apk").outputStream().use { out ->
            DesktopSelfTest::class.java.getResourceAsStream(DesktopSelfTest.EXTENSION_RESOURCE)!!.use { it.copyTo(out) }
        }
        File(apks, "notes.txt").writeText("not an extension")
        val checks = DesktopSelfTest.extensionChecks(apks)
        checks.map { it.name } shouldContainExactly listOf("extension fixture.apk")
        val outcome = DesktopSelfTest.run(checks).last()
        outcome.error shouldBe null
        // The source and the five classes of FixtureClasses.branching
        outcome.detail shouldContain "1 source(s) 'Komikku self-test', 7 classes verified"

        val empty = DesktopSelfTest.run(DesktopSelfTest.extensionChecks(File(dir, "none"))).last()
        empty.passed shouldBe false
    }

    private fun resourceText(path: String) = DesktopSelfTest::class.java.getResourceAsStream(path)!!.readBytes().decodeToString()

    private companion object {
        val REQUIRED = listOf(
            "java.base", "java.desktop", "java.logging", "java.management", "java.naming", "java.net.http",
            "java.prefs", "java.scripting", "java.security.jgss", "java.sql", "java.xml", "jdk.charsets",
            "jdk.crypto.ec", "jdk.localedata", "jdk.naming.dns", "jdk.security.auth", "jdk.unsupported", "jdk.zipfs",
        )
    }
}
