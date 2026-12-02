package app.komikku.desktop.network

import android.app.Application
import app.komikku.desktop.DesktopServices
import app.komikku.desktop.extensions.DesktopExtensionHostEnvironment
import eu.kanade.tachiyomi.network.GET
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.DesktopPreferenceStore
import java.io.File
import java.io.IOException

/**
 * REVIEW_STEP_TEXT_CLASSES.md finding 5: during the link check the app's HTTP client, and every client an extension
 * derives from it, refuses requests that do not go to loopback, before anything is resolved or sent; the refusals are
 * reported per extension. In the app nothing is refused. `PER_CLASS` with one data folder, as the link check's host
 * environment boots `DesktopInjekt` there (DesktopDataDirTeardown).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RequestRefusalTest {

    /**
     * The class's data folder: a `@BeforeAll` parameter, which JUnit deletes after the class (after
     * DesktopDataDirTeardown closed the files the app keeps open there). A `@TempDir` field is a new folder for each
     * test even in `PER_CLASS`, deleted after it while the HTTP cache of [services] still had its journal open, which
     * Windows does not allow (CI run 46802077128, windows-2022).
     */
    private lateinit var dir: File

    @BeforeAll
    fun createDataFolder(@TempDir folder: File) {
        dir = folder
    }

    private var server = MockWebServer()

    private val services by lazy {
        DesktopServices(
            application = Application(dir.resolve("data")),
            preferenceStore = DesktopPreferenceStore(dir.resolve("preferences.json")),
        )
    }

    @AfterEach
    fun reset() {
        RequestRefusal.reason = null
        RequestRefusal.drainRefused()
        server.close()
        server = MockWebServer()
    }

    @AfterAll
    fun closeCache() {
        services.network.client.cache?.close()
    }

    @Test
    fun `while refusing, a derived client fails non-loopback requests and still reaches loopback`() {
        server.start()
        server.enqueue(MockResponse.Builder().code(200).body("local").build())
        RequestRefusal.reason = "link check"
        // As an extension builds its client
        val client = services.network.client.newBuilder().build()

        val refused = shouldThrow<IOException> { client.newCall(GET("https://config.example.invalid/remote.json")).execute() }
        refused.message shouldContain "link check: no network (GET config.example.invalid)"
        shouldThrow<IOException> { client.newCall(GET("http://10.0.0.1/a")).execute() }
        client.newCall(GET(server.url("/").toString())).execute().use { it.body.string() shouldBe "local" }

        RequestRefusal.drainRefused() shouldBe listOf("GET config.example.invalid", "GET 10.0.0.1")
        RequestRefusal.drainRefused().shouldBeEmpty()
    }

    @Test
    fun `the link check's host environment turns the refusal on and reports what it refused`() {
        val environment = DesktopExtensionHostEnvironment()
        environment.prepare(dir.resolve("app"))
        RequestRefusal.reason shouldBe "link check"
        shouldThrow<IOException> { services.network.client.newCall(GET("https://example.invalid/")).execute() }
        environment.refusedRequests() shouldBe listOf("GET example.invalid")
    }

    @Test
    fun `the app refuses nothing`() {
        RequestRefusal.reason shouldBe null
        server.start()
        server.enqueue(MockResponse.Builder().code(204).build())
        services.network.client.newCall(GET(server.url("/").toString())).execute().use { it.code shouldBe 204 }
        RequestRefusal.drainRefused().shouldBeEmpty()
    }
}
