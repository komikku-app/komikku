package app.komikku.desktop.network

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The first application interceptor of the desktop HTTP client ([DesktopNetworkHelper]): while [reason] is set, every
 * request that does not go to loopback fails with an [IOException] naming it, before anything is resolved or sent, and
 * is recorded ([drainRefused]). The link check sets it (`DesktopExtensionHostEnvironment`), so creating sources and
 * building their clients makes no request even when extension code tries (REVIEW_STEP_TEXT_CLASSES.md finding 5).
 * Unset in the app, where it only costs one volatile read per request.
 */
object RequestRefusal : Interceptor {

    @Volatile
    var reason: String? = null

    private val refused = ConcurrentLinkedQueue<String>()

    /** The refused requests (method and host) since the last call. */
    fun drainRefused(): List<String> = generateSequence { refused.poll() }.toList()

    override fun intercept(chain: Interceptor.Chain): Response {
        val reason = reason
        val request = chain.request()
        if (reason == null || isLoopback(request.url.host)) return chain.proceed(request)
        refused += "${request.method} ${request.url.host}"
        throw IOException("$reason: no network (${request.method} ${request.url.host})")
    }

    /** Whether [host] is loopback, without a DNS lookup: `localhost` or an IP literal (which `getByName` only parses). */
    private fun isLoopback(host: String): Boolean = host == "localhost" || host.endsWith(".localhost") ||
        ((IPV4.matches(host) || ':' in host) && runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false))

    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
}
