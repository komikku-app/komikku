package app.komikku.desktop.extension.linkcheck

import app.komikku.desktop.extension.dex.DexJarConverter
import app.komikku.desktop.extension.testing.FixtureApk
import app.komikku.desktop.extension.testing.FixtureClasses
import app.komikku.desktop.extension.testing.TestSigningKey
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

/** Registered in `META-INF/services` of the tests: the fixtures' sources need nothing from the host. */
class TestHostEnvironment : ExtensionHostEnvironment {
    override fun prepare(dataDir: File) {
        prepared = dataDir
    }

    override fun refusedRequests(): List<String> = synchronized(refused) { refused.toList().also { refused.clear() } }

    companion object {
        var prepared: File? = null

        /** What the host's network refused, as `DesktopExtensionHostEnvironment` records it. */
        val refused = mutableListOf<String>()
    }
}

/** Static calls the fixtures' `client` getters make (`FixtureClasses.httpSource`'s `clientCall`). */
object ClientCalls {
    /** Released by the test that hangs a check, so its thread ends after the test. */
    val release = java.util.concurrent.CountDownLatch(1)

    /** A request the host refuses (the extension catches the failure and goes on, as a remote config fallback does). */
    @JvmStatic
    fun request() {
        synchronized(TestHostEnvironment.refused) { TestHostEnvironment.refused += "GET config.example.invalid" }
    }

    /** A client getter that ignores interrupts until [release]. */
    @JvmStatic
    fun hang() {
        while (true) {
            try {
                release.await()
                return
            } catch (_: InterruptedException) {
            }
        }
    }
}

class CatalogueCheckTest {

    @TempDir
    lateinit var dir: File

    /** A protobuf length-delimited field [number] holding [payload]. */
    private fun field(number: Int, payload: ByteArray): ByteArray {
        var length = payload.size
        val varint = mutableListOf<Byte>()
        while (length >= 0x80) {
            varint += ((length and 0x7f) or 0x80).toByte()
            length = length ushr 7
        }
        varint += length.toByte()
        return byteArrayOf(((number shl 3) or 2).toByte()) + varint.toByteArray() + payload
    }

    @Test
    fun `reads the APK URLs of a gzip-compressed protobuf index and of a JSON index`() {
        // Keiyoushi's shape: extensions with name, package, APK and jar URLs, sources with a home page
        val first = "https://github.com/keiyoushi/extensions/releases/download/x/tachiyomi-id.apkomik-v1.6.2.apk"
        val second = "https://github.com/keiyoushi/extensions/releases/download/x/tachiyomi-all.vinnieVeritas-v1.6.1.apk"
        fun extension(name: String, apk: String) = field(
            1,
            field(1, name.toByteArray()) + field(2, "eu.kanade.tachiyomi.extension.$name".toByteArray()) +
                field(3, field(1, apk.toByteArray()) + field(2, apk.replace(".apk", ".jar").toByteArray())) +
                field(4, field(4, "https://01.apkomik.com".toByteArray())),
        )
        val protobuf = extension("id.apkomik", first) + extension("all.vinnieVeritas", second) + extension("id.apkomik", first)
        val gzip = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(protobuf) } }.toByteArray()

        CatalogueIndex.apkUrls("https://example.invalid/index.pb", gzip) shouldContainExactly listOf(first, second)

        val json = """[{"name":"A","pkg":"x","apk":"tachiyomi-en.a-v1.4.1.apk"},{"apk": "tachiyomi-all.b-v1.4.2.apk"}]"""
        CatalogueIndex.apkUrls("https://example.invalid/repo/index.min.json", json.toByteArray()) shouldContainExactly listOf(
            "https://example.invalid/repo/apk/tachiyomi-en.a-v1.4.1.apk",
            "https://example.invalid/repo/apk/tachiyomi-all.b-v1.4.2.apk",
        )
    }

    private fun apk(pkg: String, constructorCall: Pair<String, String>? = null): File {
        val work = File(dir, "work-$pkg").apply { mkdirs() }
        val className = pkg.replace('.', '/') + "/FixtureSource"
        val jar = File(work, "classes.jar")
        FixtureClasses.jar(
            jar,
            mapOf(
                className to FixtureClasses.source(className, 1L, "Fixture", constructorCall = constructorCall),
                "$className\$Unused" to FixtureClasses.classCalling(
                    "$className\$Unused",
                    "android/hardware/Camera",
                    "open",
                    "()V",
                ),
            ),
        )
        return File(dir, "$pkg.apk").also { apk ->
            FixtureApk(packageName = pkg, sourceClass = ".FixtureSource", dex = FixtureClasses.dex(jar, work))
                .writeSigned(apk, TestSigningKey.rsa())
        }
    }

    /** An extension whose one source is an `HttpSource` whose `client` calls [clientCall] first. */
    private fun httpApk(pkg: String, clientCall: Pair<String, String>? = null): File {
        val work = File(dir, "work-$pkg").apply { mkdirs() }
        val className = pkg.replace('.', '/') + "/FixtureSource"
        val jar = File(work, "classes.jar")
        FixtureClasses.jar(jar, mapOf(className to FixtureClasses.httpSource(className, "Fixture", clientCall)))
        return File(dir, "$pkg.apk").also { apk ->
            FixtureApk(packageName = pkg, sourceClass = ".FixtureSource", dex = FixtureClasses.dex(jar, work))
                .writeSigned(apk, TestSigningKey.rsa())
        }
    }

    private fun report(apk: File, buildClients: Boolean = false, checks: ExtensionChecks? = null): String {
        val loader = javaClass.classLoader
        val checks = checks ?: ExtensionChecks(
            verify = true,
            createSources = true,
            compatUsage = true,
            loader,
            File(dir, "data"),
            buildClients = buildClients,
        )
        val jar = File(dir, apk.nameWithoutExtension + ".jar").also { DexJarConverter.convert(apk, it) }
        val links = LinkChecker(loader, trackHostClass = checks::isCompatClass).check(jar)
        return StringBuilder(links.format(apk.name)).also { checks.appendTo(it, apk, jar, links) }.toString()
    }

    @Test
    fun `verifies, creates the sources and lists the compat classes an extension uses`() {
        val looping = report(apk("eu.kanade.tachiyomi.extension.en.looping", "android/os/Looper" to "loop"))
        val plain = report(apk("eu.kanade.tachiyomi.extension.en.plain"))

        looping shouldContain "android.hardware.Camera  <- "
        // The missing class is only referenced in a method body: the classes still link
        looping shouldContain "Verification: 2 verified, 0 rejected, 0 unresolved"
        looping shouldContain "Sources: unsupported on desktop: needs android.os.Looper.loop()"
        looping shouldContain "Compat classes used: android.os.Looper"
        plain shouldContain "Sources: 1 created"
        plain shouldContain "Compat classes used: none"
        TestHostEnvironment.prepared shouldBe File(dir, "data/app")

        val summary = CatalogueSummary.summarize((looping + "\n" + plain).lineSequence())
        summary shouldContain "| Checked | 2 |"
        summary shouldContain "| Every class verifies | 2 |"
        summary shouldContain "| Sources created | 1 of 2 |"
        summary shouldContain "| Sources not created: unsupported on desktop | 1 |"
        summary shouldContain "| Reference a missing `android.*` class anywhere | 2 |"
        summary shouldContain "| `android.hardware.Camera` | 2 | 1 | eu.kanade.tachiyomi.extension.en.looping.apk, " +
            "eu.kanade.tachiyomi.extension.en.plain.apk |"
        summary shouldContain "| `android.os.Looper` | 1 |"
    }

    /** REVIEW_STEP_TEXT_CLASSES.md finding 5: requests of extension code are refused and reported; a hung check is bounded. */
    @Test
    fun `reports the requests the host refused and stops instantiating after checks that do not stop`() {
        val calls = ClientCalls::class.java.name.replace('.', '/')
        val online = report(httpApk("eu.kanade.tachiyomi.extension.en.online", calls to "request"), buildClients = true)
        online shouldContain "Clients: 1 of 1 built"
        online shouldContain "Network: 1 requests refused (GET config.example.invalid)"
        report(httpApk("eu.kanade.tachiyomi.extension.en.offline"), buildClients = true) shouldNotContain "Network:"

        val checks = ExtensionChecks(
            verify = false,
            createSources = true,
            compatUsage = false,
            javaClass.classLoader,
            File(dir, "data"),
            sourceTimeoutSeconds = 1,
            buildClients = true,
            stopWaitSeconds = 0,
        )
        try {
            val hung = (1..9).map { report(httpApk("eu.kanade.tachiyomi.extension.en.hung$it", calls to "hang"), checks = checks) }
            // The source's class name, not its `name` (extension code on the checking thread)
            hung[0] shouldContain "Clients: failed: no result after 1 s (eu.kanade.tachiyomi.extension.en.hung1.FixtureSource)"
            hung[7] shouldContain "Clients: failed: no result after 1 s"
            hung[8] shouldContain "Sources: skipped: 8 earlier checks did not stop after their timeout"
        } finally {
            ClientCalls.release.countDown()
        }
    }

    @Test
    fun `builds the HTTP client of every source and names what stops one`() {
        val plain = report(httpApk("eu.kanade.tachiyomi.extension.en.http"), buildClients = true)
        // The shape of F2: the client adds an interceptor whose class needs a class desktop lacks
        val textual = report(httpApk("eu.kanade.tachiyomi.extension.en.textual", "android/text/MissingLayout" to "make"), buildClients = true)
        val looping = report(httpApk("eu.kanade.tachiyomi.extension.en.loopclient", "android/os/Looper" to "loop"), buildClients = true)
        val withoutClients = report(httpApk("eu.kanade.tachiyomi.extension.en.unbuilt", "android/os/Looper" to "loop"))

        plain shouldContain "Sources: 1 created"
        plain shouldContain "Clients: 1 of 1 built"
        textual shouldContain "Sources: 1 created"
        textual shouldContain "Clients: failed: "
        textual shouldContain "android.text.MissingLayout"
        textual shouldContain "(Fixture)"
        looping shouldContain "Clients: unsupported on desktop: needs android.os.Looper.loop() (Fixture)"
        withoutClients shouldContain "Sources: 1 created"
        withoutClients shouldNotContain "Clients:"

        val summary = CatalogueSummary.summarize(listOf(plain, textual, looping).joinToString("\n").lineSequence())
        summary shouldContain "| Converted (dex2jar) | 3 |"
        summary shouldContain "| Sources created | 3 of 3 |"
        summary shouldContain "| HTTP client built for every source | 1 of 3 |"
        summary shouldContain "| HTTP client not built: unsupported on desktop | 1 |"
        summary shouldContain "### HTTP clients not built (2)"
        summary shouldContain "| eu.kanade.tachiyomi.extension.en.loopclient.apk | unsupported on desktop: needs android.os.Looper.loop() (Fixture) |"
    }

    @Test
    fun `summarises failed conversions and untranslated methods`() {
        val report = """
            (2 method(s) of b.apk could not be translated by dex2jar)
            == a.apk: failed: java.io.IOException: truncated
            == b.apk: 10 classes checked
            All references resolve.
        """.trimIndent()

        val summary = CatalogueSummary.summarize(report.lineSequence())

        summary shouldContain "| Converted (dex2jar) | 1 |"
        summary shouldContain "| … with every method translated | 0 |"
        summary shouldContain "| Every reference resolves (link check, method bodies included) | 1 |"
        summary shouldContain "- a.apk: java.io.IOException: truncated"
    }
}
