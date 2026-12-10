package app.komikku.desktop.selftest

import app.komikku.desktop.extension.apk.ApkSignatureResult
import app.komikku.desktop.extension.apk.ApkSignatures
import app.komikku.desktop.extension.testing.FixtureApk
import app.komikku.desktop.extension.testing.TestSigningKey
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import mihon.domain.extension.model.REPO_SIGNATURE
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

    /** ANSWER 036: the pinned list's `signer` line, read by `--self-test-signer`, which fails (never skips) without it. */
    @Test
    fun `parses the signer option and the list's signer line`() {
        DesktopSelfTest.signerList(arrayOf("--self-test")) shouldBe null
        DesktopSelfTest.signerList(arrayOf("--self-test", "--self-test-signer=list.txt")) shouldBe "list.txt"
        DesktopSelfTest.signerList(arrayOf("--self-test", "--self-test-signer")) shouldBe ""

        DesktopSelfTest.parseSigner("# comment\nsigner $SIGNER  # why\n$PIN\n") shouldBe SIGNER
        fun failure(text: String) = shouldThrow<IllegalStateException> { DesktopSelfTest.parseSigner(text) }.message!!
        failure("$PIN\n# signer $SIGNER\n") shouldContain "no 'signer <SHA-256>' line"
        failure("signer $SIGNER\nsigner $SIGNER\n$PIN\n") shouldContain "2 signer lines"
        failure("signer\n") shouldContain "malformed signer line"
        failure("signer ${SIGNER.uppercase()}\n") shouldContain "malformed signer line"
        failure("signer ${SIGNER.drop(1)}\n") shouldContain "malformed signer line"
        failure("signer $SIGNER extra\n") shouldContain "malformed signer line"
    }

    @Test
    fun `the signer check prints both fingerprints and fails when they differ or the line is missing`() {
        val list = File(dir, "list.txt").apply { writeText("signer $SIGNER\n$PIN\n") }
        val same = DesktopSelfTest.run(listOf(DesktopSelfTest.signerCheck(list.path, SIGNER))).last()
        same.name shouldBe DesktopSelfTest.SIGNER_CHECK
        same.error shouldBe null
        same.detail shouldBe "list $SIGNER, ExtensionStore $SIGNER"

        val other = "0".repeat(64)
        val differs = DesktopSelfTest.run(listOf(DesktopSelfTest.signerCheck(list.path, other))).last()
        differs.passed shouldBe false
        differs.toString() shouldContain "the list's signer $SIGNER differs from ExtensionStore's $other"

        fun failure(path: String) = DesktopSelfTest.run(listOf(DesktopSelfTest.signerCheck(path, SIGNER))).last()
        failure(File(dir, "nosigner.txt").apply { writeText("$PIN\n") }.path).toString() shouldContain "no 'signer"
        failure(File(dir, "missing.txt").path).toString() shouldContain "no list file"
        failure("").toString() shouldContain "needs the list file"
    }

    @Test
    fun `the repository's pinned list names the signer the app trusts for Keiyoushi`() {
        // Gradle runs the tests in desktopApp/
        val list = File("../.github/desktop-test-extensions.txt")
        val outcome = DesktopSelfTest.run(listOf(DesktopSelfTest.signerCheck(list.path))).last()
        outcome.error shouldBe null
        outcome.detail shouldBe "list $REPO_SIGNATURE, ExtensionStore $REPO_SIGNATURE"
    }

    @Test
    fun `an extension APK signed by another certificate, or not at all, fails before it is loaded`() {
        val key = TestSigningKey.rsa("Pinned store")
        val signed = File(dir, "signed.apk").also { FixtureApk().writeSigned(it, key) }
        DesktopSelfTest.checkSigner(signed, key.sha256) shouldBe "signed by ${key.sha256}"
        val stranger = TestSigningKey.rsa("Someone else")
        shouldThrow<IllegalStateException> { DesktopSelfTest.checkSigner(signed, stranger.sha256) }.message shouldBe
            "signer ${key.sha256}, expected ${stranger.sha256}"
        val unsigned = File(dir, "unsigned.apk").also { FixtureApk().writeUnsigned(it) }
        shouldThrow<IllegalStateException> { DesktopSelfTest.checkSigner(unsigned, key.sha256) }.message shouldBe
            "unsigned, expected signer ${key.sha256}"

        // Through the extension checks: the self-test fixture with its own signer passes, with another one it fails
        val apks = File(dir, "apks").apply { mkdirs() }
        val fixture = File(apks, "fixture.apk")
        fixture.outputStream().use { out ->
            DesktopSelfTest::class.java.getResourceAsStream(DesktopSelfTest.EXTENSION_RESOURCE)!!.use { it.copyTo(out) }
        }
        val fixtureSigner = ApkSignatures.read(fixture).shouldBeInstanceOf<ApkSignatureResult.Signed>().sha256.single()
        val passed = DesktopSelfTest.run(DesktopSelfTest.extensionChecks(apks, fixtureSigner)).last()
        passed.error shouldBe null
        passed.detail shouldStartWith "signed by $fixtureSigner; "
        val failed = DesktopSelfTest.run(DesktopSelfTest.extensionChecks(apks, stranger.sha256)).last()
        failed.toString() shouldBe
            "FAIL extension fixture.apk: java.lang.IllegalStateException: signer $fixtureSigner, expected ${stranger.sha256}"
    }

    @Test
    fun `a missing signer line fails the whole run`() {
        val list = File(dir, "list.txt").apply { writeText("$PIN\n") }
        DesktopSelfTest.main(report = null, signerList = list.path) shouldBe 1
    }

    private fun resourceText(path: String) = DesktopSelfTest::class.java.getResourceAsStream(path)!!.readBytes().decodeToString()

    private companion object {
        const val SIGNER = "9add655a78e96c4ec7a53ef89dccb557cb5d767489fac5e785d671a5a75d4da2"
        const val PIN = "eu.kanade.tachiyomi.extension.en.a 0123456789abcdef0123456789abcdef01234567 " +
            "$SIGNER tachiyomi-en.a-v1.0.apk"

        val REQUIRED = listOf(
            "java.base", "java.desktop", "java.logging", "java.management", "java.naming", "java.net.http",
            "java.prefs", "java.scripting", "java.security.jgss", "java.sql", "java.xml", "jdk.charsets",
            "jdk.crypto.ec", "jdk.localedata", "jdk.naming.dns", "jdk.security.auth", "jdk.unsupported", "jdk.zipfs",
        )
    }
}
