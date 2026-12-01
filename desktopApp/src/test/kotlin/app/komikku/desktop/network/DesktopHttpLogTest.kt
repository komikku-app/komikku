package app.komikku.desktop.network

import android.app.Application
import android.webkit.CookieManager
import app.komikku.desktop.DesktopServices
import app.komikku.desktop.compat.DesktopLog
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.await
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.DesktopPreferenceStore
import java.io.File

/**
 * INSTRUCTION 021, F3: the "Extra" and "Extreme" log levels log every request the app's HTTP client sends (request
 * line and headers as sent, `Authorization` / `Cookie` / `Set-Cookie` values redacted) and the response code, as
 * Android's `NetworkHelper` does from "Extra" on (its logging interceptor, at the headers level). On the Mac pass the
 * "Extreme" level logged no traffic: desktop never applied the level to the client. The level applies at once, also
 * to a client built before it was set.
 */
class DesktopHttpLogTest {

    @TempDir
    lateinit var dir: File

    private val server = MockWebServer()

    private val services by lazy {
        DesktopServices(
            application = Application(dir.resolve("data")),
            preferenceStore = DesktopPreferenceStore(dir.resolve("preferences.json")),
        )
    }

    private val lines = mutableListOf<Pair<Int, String>>()
    private val previousSink = DesktopLog.sink
    private val previousPriority = DesktopLog.minPriority

    @BeforeEach
    fun start() {
        CookieManager.getInstance().removeAllCookies(null)
        server.start()
        DesktopLog.sink = { priority, tag, message -> if (tag == DesktopHttpLog.TAG) synchronized(lines) { lines += priority to message } }
    }

    @AfterEach
    fun stop() {
        DesktopLog.sink = previousSink
        DesktopLog.minPriority = previousPriority
        server.close()
        services.network.client.cache?.close()
    }

    private fun logged(): String = synchronized(lines) { lines.joinToString("\n") { it.second } }

    private fun request() {
        server.enqueue(
            MockResponse.Builder().code(400).headers(Headers.headersOf("Set-Cookie", "session=server-secret; Path=/"))
                .body("""{"error":"bad request"}""").build(),
        )
        CookieManager.getInstance().setCookie(server.url("/").toString(), "token=cookie-secret")
        val headers = Headers.headersOf("Authorization", "Bearer auth-secret", "X-Api-Version", "2")
        runBlocking { services.network.client.newCall(GET(server.url("/api/title?id=1").toString(), headers)).await() }
            .close()
    }

    @Test
    fun `at the extreme level the request line, its headers and the response code are logged, secrets redacted`() {
        // The client is built before the level is set, as when the level is changed during a session
        services.network.client
        DesktopLog.minPriority = DesktopLog.VERBOSE

        request()

        val log = logged()
        log shouldContain "--> GET ${server.url("/api/title?id=1")}"
        log shouldContain "X-Api-Version: 2"
        log shouldContain "User-Agent: "
        log shouldContain "Authorization: ██"
        log shouldContain "Cookie: ██"
        log shouldContain "<-- 400 "
        log shouldContain "Set-Cookie: ██"
        log shouldNotContain "auth-secret"
        log shouldNotContain "cookie-secret"
        log shouldNotContain "server-secret"
        // The extension's request as sent, then the response: one line each, at debug priority
        lines.size shouldBe 2
        lines.map { it.first }.distinct() shouldBe listOf(DesktopLog.DEBUG)
    }

    @Test
    fun `the extra level logs the traffic too, as Android does`() {
        DesktopLog.minPriority = DesktopLog.DEBUG
        request()
        logged() shouldContain "<-- 400 "
    }

    @Test
    fun `the minimal level logs no traffic`() {
        DesktopLog.minPriority = DesktopLog.INFO
        request()
        lines.shouldBeEmpty()
    }
}
