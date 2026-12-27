package eu.kanade.tachiyomi.network.interceptor

import io.kotest.matchers.shouldBe
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

// KMK -->
@Execution(ExecutionMode.CONCURRENT)
class CloudflareUserAgentTest {

    private val webKit = "AppleWebKit/537.36 (KHTML, like Gecko)"
    private val androidChrome = "Mozilla/5.0 (Linux; Android 10; K) $webKit Chrome/149.0.0.0 Mobile Safari/537.36"
    private val iPhoneSafari = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 Version/18.5"
    private val windowsChrome = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) $webKit Chrome/149.0.0.0 Safari/537.36"

    @Test
    fun `Only Chrome on Android is the browser a WebView is`() {
        isAndroidChrome(androidChrome) shouldBe true

        isAndroidChrome(windowsChrome) shouldBe false
        isAndroidChrome("Mozilla/5.0 (Android 14; Mobile; rv:146.0) Gecko/146.0 Firefox/146.0") shouldBe false
        isAndroidChrome("okhttp/5.5.1") shouldBe false
        isAndroidChrome(null) shouldBe false
    }

    @Test
    fun `Another user agent drops the source's client hints and keeps its other headers`() {
        val request = Request.Builder()
            .url("https://example.org/")
            .header("user-agent", windowsChrome)
            .header("Sec-CH-UA", "\"Chromium\";v=\"149\"")
            .header("sec-ch-ua-platform", "\"Windows\"")
            .header("Referer", "https://example.org/")
            .build()

        val headers = request.withUserAgent(androidChrome).headers

        headers.values("User-Agent") shouldBe listOf(androidChrome)
        headers.names().map { it.lowercase() }.toSet() shouldBe setOf("user-agent", "referer")
    }

    @Test
    fun `The same user agent keeps the source's client hints`() {
        val request = Request.Builder()
            .url("https://example.org/")
            .header("User-Agent", windowsChrome)
            .header("Sec-CH-UA-Platform", "\"Windows\"")
            .build()

        request.withUserAgent(windowsChrome) shouldBe request
        request.withUserAgent(null) shouldBe request
    }

    @Test
    fun `A challenged request may need the Android user agent once there is a clearance`() {
        mayNeedAndroidUserAgent(windowsChrome, clearance = "token") shouldBe true
        mayNeedAndroidUserAgent(iPhoneSafari, clearance = "token") shouldBe true

        mayNeedAndroidUserAgent(windowsChrome, clearance = null) shouldBe false
        mayNeedAndroidUserAgent(windowsChrome, clearance = "") shouldBe false
    }

    @Test
    fun `A source with an Android user agent never needs another one`() {
        mayNeedAndroidUserAgent(androidChrome, clearance = "token") shouldBe false
        mayNeedAndroidUserAgent(androidChrome.replace("149", "120"), clearance = "token") shouldBe false
    }

    @Test
    fun `A challenge is solved as the source first, then as Android`() {
        challengeUserAgents(windowsChrome, sent = windowsChrome) shouldBe listOf(windowsChrome, androidChrome)
        // Sent again as Android because of a clearance, which says nothing about the source's user agent
        challengeUserAgents(windowsChrome, sent = androidChrome) shouldBe listOf(windowsChrome, androidChrome)
    }

    @Test
    fun `A challenge that refused the source's user agent is solved as Android right away`() {
        challengeUserAgents(windowsChrome, sent = androidChrome, isSourceRefused = true) shouldBe listOf(androidChrome)
        challengeUserAgents(windowsChrome, sent = windowsChrome, isSourceRefused = true) shouldBe listOf(androidChrome)
    }

    @Test
    fun `A source's own Android user agent is the only one to solve with`() {
        val olderChrome = androidChrome.replace("149", "120")

        challengeUserAgents(androidChrome, sent = androidChrome) shouldBe listOf(androidChrome)
        challengeUserAgents(olderChrome, sent = olderChrome) shouldBe listOf(olderChrome)
    }

    @Test
    fun `A user agent set by a source's interceptor is the only one to solve with`() {
        challengeUserAgents(windowsChrome, sent = iPhoneSafari) shouldBe listOf(iPhoneSafari)
        challengeUserAgents(androidChrome, sent = windowsChrome) shouldBe listOf(windowsChrome)
        challengeUserAgents(windowsChrome, sent = iPhoneSafari, isSourceRefused = true) shouldBe listOf(iPhoneSafari)
    }

    @Test
    fun `A page that isn't challenged is only requested as the source`() {
        val (code, sent) = send { 200 }

        code shouldBe 200
        sent shouldBe listOf(windowsChrome)
    }

    @Test
    fun `A challenged page is requested again with the fallback`() {
        val (code, sent) = send { if (it == androidChrome) 200 else 403 }

        code shouldBe 200
        sent shouldBe listOf(windowsChrome, androidChrome)
    }

    @Test
    fun `A challenged page is not requested again without another user agent to try`() {
        send(fallback = null) { 403 } shouldBe (403 to listOf(windowsChrome))
    }

    @Test
    fun `A challenged page is not requested again if an interceptor would replace the user agent`() {
        send(override = iPhoneSafari) { 403 } shouldBe (403 to listOf(iPhoneSafari))
    }

    private fun challengeUserAgents(source: String, sent: String, isSourceRefused: Boolean = false): List<String?> {
        return challengeUserAgents(source, sent, androidChrome, isSourceRefused)
    }

    /**
     * Returns the response code a source with a Windows user agent gets, and the user agents the site was sent. The
     * [override] is one that an interceptor of the source sets.
     */
    private fun send(
        fallback: String? = androidChrome,
        override: String? = null,
        site: (userAgent: String) -> Int,
    ): Pair<Int, List<String>> {
        val sent = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> chain.proceed(chain.request()) { if (it.code == 403) fallback else null } }
            .addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(
                    if (override == null) request else request.newBuilder().header("User-Agent", override).build(),
                )
            }
            .addInterceptor { chain ->
                val userAgent = chain.request().header("User-Agent")!!
                sent += userAgent
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_2)
                    .code(site(userAgent))
                    .message("")
                    .body("".toResponseBody())
                    .build()
            }
            .build()
        val request = Request.Builder().url("https://example.org/").header("User-Agent", windowsChrome).build()

        return client.newCall(request).execute().use { it.code } to sent
    }
}
// KMK <--
