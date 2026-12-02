package app.komikku.desktop.network

import android.app.Application
import android.webkit.CookieManager
import app.komikku.desktop.DesktopServices
import app.komikku.desktop.compat.DesktopLog
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.await
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.FormBody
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
        val headers = Headers.headersOf(
            "Authorization", "Bearer auth-secret", "X-Api-Version", "2",
            // Kitsu's search key (KitsuApi) and a common extension header
            "X-Algolia-API-Key", "algolia-secret", "X-Auth-Token", "token-secret", "X-Manga-Platform", "3",
        )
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
        log shouldNotContain "algolia-secret"
        log shouldNotContain "token-secret"
        log shouldContain "X-Algolia-API-Key: ██"
        log shouldContain "X-Manga-Platform: 3"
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
    fun `credentials in the URL are redacted in the request and response lines, Kavita's apiKey among them`() {
        DesktopLog.minPriority = DesktopLog.DEBUG
        server.enqueue(MockResponse.Builder().code(401).build())
        // The borrowed Kavita tracker's authentication (KavitaApi), and Keiyoushi's Kavita extension's
        val url = server.url("/api/Plugin/authenticate?apiKey=kavita-secret&pluginName=Tachiyomi-Kavita")
        runBlocking { services.network.client.newCall(POST(url.toString(), body = FormBody.Builder().build())).await() }.close()

        val log = logged()
        log shouldNotContain "kavita-secret"
        log shouldContain "--> POST ${server.url("/api/Plugin/authenticate")}?apiKey=${LogRedaction.MASK}&pluginName=Tachiyomi-Kavita"
        log shouldContain "<-- 401 Client Error POST ${server.url("/api/Plugin/authenticate")}?apiKey=${LogRedaction.MASK}&pluginName=Tachiyomi-Kavita"
    }

    @Test
    fun `a redirect's Location and the followed request have their code and state redacted`() {
        DesktopLog.minPriority = DesktopLog.DEBUG
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/done?code=oauth-code&state=oauth-state&x=1").build())
        server.enqueue(MockResponse.Builder().code(200).build())
        runBlocking { services.network.client.newCall(GET(server.url("/login").toString())).await() }.close()

        val log = logged()
        log shouldNotContain "oauth-code"
        log shouldNotContain "oauth-state"
        log shouldContain "Location: /done?code=${LogRedaction.MASK}&state=${LogRedaction.MASK}&x=1"
        log shouldContain "--> GET ${server.url("/done")}?code=${LogRedaction.MASK}&state=${LogRedaction.MASK}&x=1"
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 3: OkHttp keeps the user info in the request's URL, though it never sends it. */
    @Test
    fun `the password in a URL's user info is not logged`() {
        DesktopLog.minPriority = DesktopLog.DEBUG
        server.enqueue(MockResponse.Builder().code(200).build())
        val url = server.url("/api/v1/series?page=0").newBuilder().username("me").password("server-password").build()
        runBlocking { services.network.client.newCall(GET(url.toString())).await() }.close()

        val log = logged()
        log shouldNotContain "server-password"
        log shouldContain "--> GET http://me:${LogRedaction.MASK}@${server.hostName}:${server.port}/api/v1/series?page=0"
        log shouldContain "<-- 200 "
    }

    @Test
    fun `the minimal level logs no traffic`() {
        DesktopLog.minPriority = DesktopLog.INFO
        request()
        lines.shouldBeEmpty()
    }
}
