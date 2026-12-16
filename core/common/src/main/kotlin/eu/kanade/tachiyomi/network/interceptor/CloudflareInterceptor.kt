package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.network.WebViewProxy
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import eu.kanade.tachiyomi.util.system.toast
import exh.log.xLogE
import logcat.LogPriority
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    defaultUserAgentProvider: () -> String,
    // KMK -->
    private val androidUserAgentProvider: () -> String,
    // KMK <--
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    // Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests wait for
    // one WebView instead of each opening their own
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()

    // KMK -->
    // How many times a challenge was solved, or failed, for each host. Only changed under the host's write lock.
    private val solveAttempts = ConcurrentHashMap<String, Int>()
    // KMK <--

    // KMK -->
    // Which of a host's attempts was the last for each site it redirects to, as one for another site says nothing about
    // this one's challenge. The same host if it didn't redirect.
    private val lastAttempts = ConcurrentHashMap<Pair<String, String>, Int>()

    // Hosts whose challenge refused the source's user agent but passed with an Android one, which their next challenge is
    // solved with right away
    private val androidUserAgentHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()
    // KMK <--

    private val listenerScript = """
        addEventListener("message", ({data}) => {
            if (data?.source === "cloudflare-challenge") {
                mihon?.postMessage(data.event);
            }
        })
    """.trimIndent()

    override fun shouldIntercept(response: Response): Boolean {
        // Check if Cloudflare anti-bot is on
        // Checking the cf-mitigated header is the official way to detect a Cloudflare challenge:
        // https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        return response.header("cf-mitigated") == "challenge" && response.header("Server") in SERVER_CHECK
    }

    // KMK -->
    override fun intercept(chain: Interceptor.Chain): Response = intercept(chain, isRetry = false)

    private fun intercept(chain: Interceptor.Chain, isRetry: Boolean): Response {
        // KMK <--
        val request = chain.request()
        val lock = hostLocks.computeIfAbsent(request.url.host) { ReentrantReadWriteLock() }

        // KMK -->
        val host = request.url.host
        // KMK -->
        // Only wait here for a solve that is running, and send the request without the lock: a source's interceptor can
        // wait for a request of its own to the same host on another thread, which would never get the write lock while
        // this one held the read lock. Reading the clearance before sending also notices one earned meanwhile outside
        // the lock, by the WebView screen or a request to another subdomain.
        val (clearanceBefore, attempt) = lock.read { clearance(request.url) to solveAttempts[host] }
        val response = chain.send(request)
        if (!shouldIntercept(response)) return response
        // The site may have redirected the request and challenged it there. That is where it has to be solved, and where
        // the clearance is stored: one for https isn't even visible from http.
        val challenged = response.request
        val clearance = if (challenged.url.origin() == request.url.origin()) {
            clearanceBefore
        } else {
            response.sentClearance()
        }
        val site = host to challenged.url.host
        var isClearedMeanwhile = false
        // KMK <--
        // KMK <--

        // KMK -->
        // No request is sent while its thread holds this lock, so one made from within another to the same host, like an
        // extension refreshing a token, can't wait on itself
        // KMK <--
        lock.write {
            // KMK -->
            // The wait for another request's solve can be long enough for this one to not be needed anymore
            if (chain.call().isCanceled()) {
                response.close()
                throw IOException("Canceled")
            }
            // KMK <--
            // Another request may have solved the challenge while this one waited
            if (isCleared(/* KMK --> */ challenged.url /* KMK <-- */, clearance)) {
                response.close()
                // KMK -->
                isClearedMeanwhile = true
                // KMK <--
            } else {
                // KMK -->
                // Another request tried to solve it while this one waited and failed, so opening another WebView for
                // the same challenge would only fail again after keeping every request to the host waiting
                if (/* KMK --> */ (lastAttempts[site] ?: 0) > (attempt ?: 0) /* KMK <-- */) {
                    response.close()
                    throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure))
                }
                // KMK <--
                if (!prepareWebView()) return response
                // KMK -->
                try {
                    solve(/* KMK --> */ challenged /* KMK <-- */, response, clearance/* KMK --> */, request/* KMK <-- */)
                } finally {
                    /* KMK --> */ lastAttempts[site] = /* KMK <-- */ solveAttempts.merge(host, 1, Int::plus)!!
                }
                // KMK <--
            }
        }

        // KMK -->
        // Solve the challenge after all if the new clearance doesn't work either
        if (isClearedMeanwhile && !isRetry) return intercept(chain, isRetry = true)
        return chain.send(request)
        // KMK <--
    }

    override fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response {
        // KMK -->
        solve(response.request, response, clearance(response.request.url), request)
        return chain.send(request)
        // KMK <--
    }

    // KMK -->
    /** Sends the [request], and again with an Android user agent if the clearance may only work with that one. */
    private fun Interceptor.Chain.send(request: Request): Response = proceed(request) { response ->
        val mayNeedAndroid = shouldIntercept(response) &&
            // MangaDex sends a browser user agent to its own bot challenge, see MangaDexUserAgentInterceptor
            !MangaDexUserAgentInterceptor.isMangaDexHost(response.request.url.host) &&
            mayNeedAndroidUserAgent(request.header("User-Agent"), clearance(response.request.url))
        if (mayNeedAndroid) androidUserAgentProvider() else null
    }
    // KMK <--

    private fun clearance(url: HttpUrl): String? {
        return cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value
    }

    // KMK -->
    /** The clearance this response's request was sent with, which only the request OkHttp sent over the network has. */
    private fun Response.sentClearance(): String? {
        return networkResponse?.request?.header("Cookie").orEmpty()
            .split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("cf_clearance=") }
            ?.substringAfter("=")
    }
    // KMK <--

    private fun isCleared(url: HttpUrl, previousClearance: String?): Boolean {
        val clearance = clearance(url)
        return !clearance.isNullOrBlank() && clearance != previousClearance
    }

    private fun solve(
        request: Request,
        response: Response,
        clearance: String?,
        // KMK -->
        sourceRequest: Request,
        // KMK <--
    ) {
        try {
            response.close()
            cookieManager.remove(request.url, COOKIE_NAMES, 0)
            // KMK -->
            // The clearance only works from the address it was earned from, so the WebView has to use OkHttp's.
            // Released after the WebView, which is destroyed on the main thread too.
            WebViewProxy.acquireBlocking().use {
                val host = sourceRequest.url.host
                val userAgents = if (MangaDexUserAgentInterceptor.isMangaDexHost(request.url.host)) {
                    listOf(request.header("User-Agent"))
                } else {
                    challengeUserAgents(
                        source = sourceRequest.header("User-Agent"),
                        sent = request.header("User-Agent"),
                        android = androidUserAgentProvider(),
                        isSourceRefused = host in androidUserAgentHosts,
                    )
                }
                val hasFallback = userAgents.size > 1
                try {
                    // KMK <--
                    resolveWithWebView(
                        request/* KMK --> */.withUserAgent(userAgents.first())/* KMK <-- */,
                        clearance,
                        /* KMK --> */ hasFallback, /* KMK <-- */
                    )
                    // KMK -->
                } catch (e: CloudflareBypassException) {
                    androidUserAgentHosts.remove(host)
                    if (!e.isRejected || !hasFallback) throw e
                    resolveWithWebView(request.withUserAgent(userAgents.last()), clearance, hasFallback = false)
                    androidUserAgentHosts.add(host)
                }
            }
            // KMK <--
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), e)
        } catch (e: Exception) {
            // KMK -->
            // Throwing it cleared the flag, which whoever runs this thread may still check
            if (e is InterruptedException) Thread.currentThread().interrupt()
            // KMK <--
            throw IOException(e)
        }
    }

    private fun resolveWithWebView(
        originalRequest: Request,
        originalClearance: String?,
        // KMK -->
        // Whether a rejected challenge is solved once more with another user agent
        hasFallback: Boolean,
        // KMK <--
    ) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null
        var listenerScriptHandler: ScriptHandler? = null
        val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)

        var challengeFound = false
        var cloudflareBypassed = false
        var challengeFailed = false
        // KMK -->
        var isInteractive = false
        // KMK <--
        var isRenderProcessGone = false

        val origRequestUrl = originalRequest.url.toString()
        // A WebView can only load a page with GET, and loading the url of another method usually reaches an
        // endpoint that answers GET without a challenge to solve. The clearance covers the whole site, so it's
        // earned on the site's root page instead.
        val challengeUrl = if (originalRequest.method == "GET") {
            origRequestUrl
        } else {
            originalRequest.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
        val headers = originalRequest.headers.toWebViewHeaders()

        // KMK -->
        var hasWebViewFailed = false

        // Anything the WebView throws on the main thread, like while it is being updated, would kill the app
        fun executeCatching(block: () -> Unit) = executor.execute {
            try {
                block()
            } catch (e: Throwable) {
                // Only the host, as this also goes to the log file and Crashlytics
                xLogE("WebView failed during Cloudflare bypass: host=${originalRequest.url.host}", e)
                hasWebViewFailed = true
                latch.countDown()
            }
        }
        // KMK <--

        /* KMK --> */ executeCatching /* KMK <-- */ {
            webview = createWebView(originalRequest)

            fun onChallengeEvent(event: String) {
                when (event) {
                    // The challenge cannot be solved non-interactively, abort.
                    "interactiveBegin" -> {
                        // KMK -->
                        isInteractive = true
                        // KMK <--
                        latch.countDown()
                    }
                    "fail" -> {
                        challengeFailed = true
                        latch.countDown()
                    }
                }
            }

            if (useIsolatedWorld) {
                // An isolated world keeps the bridge out of the page's reach
                val world = WebViewCompat.getExecutionWorld(webview, "mihon")
                val origins = setOf(originalRequest.url.origin())
                WebViewCompat.addWebMessageListener(webview, "mihon", origins, world) { _, message, _, isMainFrame, _ ->
                    if (isMainFrame) message.data?.let(::onChallengeEvent)
                }
                listenerScriptHandler = WebViewCompat.addJavaScriptOnEvent(
                    webview,
                    listenerScript,
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                    origins,
                    world,
                )
            } else {
                webview.addJavascriptInterface(
                    object {
                        @Suppress("unused")
                        @JavascriptInterface
                        fun postMessage(event: String) {
                            // KMK -->
                            // WebView calls this on its JavaBridge thread: handle the event on the main thread, as
                            // the isolated-world listener does, so onPageFinished sees what it sets
                            executor.execute { onChallengeEvent(event) }
                            // KMK <--
                        }
                    },
                    "mihon",
                )
            }

            webview.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (!challengeFailed && isCleared(originalRequest.url, originalClearance)) {
                        cloudflareBypassed = true
                        latch.countDown()
                    }

                    if (url == challengeUrl) {
                        if (!challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        } else if (!useIsolatedWorld) {
                            view.evaluateJavascript(listenerScript, null)
                        }
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        if (errorResponse?.responseHeaders["cf-mitigated"] == "challenge") {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // Not handling it kills the app, failing the bypass is enough
                    logcat(LogPriority.ERROR) {
                        "WebView renderer gone during Cloudflare bypass: crashed=${detail.didCrash()}, " +
                            "priority=${detail.rendererPriorityAtExit()}, url=$origRequestUrl"
                    }
                    isRenderProcessGone = true
                    latch.countDown()
                    return true
                }
            }

            webview.loadUrl(challengeUrl, headers)
        }

        // KMK -->
        // The WebView has to be destroyed even if this thread is interrupted
        val interruption = try {
            // KMK <--
            latch.awaitFor30Seconds()
            // KMK -->
            null
        } catch (e: InterruptedException) {
            e
        }
        // KMK <--

        /* KMK --> */ executeCatching /* KMK <-- */ {
            // KMK -->
            // A toast can only be shown from here: it throws on the request's own thread, which has no looper
            val isRetried = hasFallback && (isInteractive || challengeFailed)
            // After a failed setup, only destroy the WebView: what threw there may throw here too
            // KMK <--
            // Only destroy can be called on a WebView whose renderer is gone
            if (
                !cloudflareBypassed && !isRenderProcessGone &&
                /* KMK --> */ !hasWebViewFailed && interruption == null && !isRetried && /* KMK <-- */
                webview?.isOutdated() == true
            ) {
                // Prompt user to update WebView if it seems too outdated
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }

            webview?.run {
                if (!isRenderProcessGone/* KMK --> */ && !hasWebViewFailed/* KMK <-- */) {
                    if (useIsolatedWorld) {
                        WebViewCompat.removeWebMessageListener(
                            this,
                            WebViewCompat.getExecutionWorld(this, "mihon"),
                            "mihon",
                        )
                    } else {
                        removeJavascriptInterface("mihon")
                    }
                    listenerScriptHandler?.remove()
                    stopLoading()
                }
            }
        }
        // KMK -->
        // Apart from the block above, so it runs even if that one throws
        executeCatching { webview?.destroy() }

        if (interruption != null) throw interruption
        // KMK <--

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            // KMK -->
            // The WebView screen may have earned a clearance meanwhile: retry with it rather than remove it
            if (!challengeFailed && isCleared(originalRequest.url, originalClearance)) return
            // KMK <--
            // A clearance from a failed challenge would only be rejected again
            cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
            throw CloudflareBypassException(/* KMK --> */ isRejected = isInteractive || challengeFailed /* KMK <-- */)
        }
    }
}

// An origin rule without a port only matches the scheme's default one
private fun HttpUrl.origin(): String {
    return if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"
}

private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException(
    // KMK -->
    /** Whether Cloudflare refused to let the WebView pass on its own, rather than the solve running out of time. */
    val isRejected: Boolean,
    // KMK <--
) : Exception()

// KMK -->
/** Whether [userAgent] is of the browser that the WebView really is. */
internal fun isAndroidChrome(userAgent: String?): Boolean {
    return userAgent != null && "Android" in userAgent && "Chrome/" in userAgent
}

/**
 * Whether a request that was challenged with the [source]'s user agent may pass with an Android one: there is a
 * [clearance], which only works with the user agent that earned it. Whether there is one says more than what the
 * interceptor remembers, as a clearance covers the site's other subdomains too and outlives the app.
 */
internal fun mayNeedAndroidUserAgent(source: String?, clearance: String?): Boolean {
    return !isAndroidChrome(source) && !clearance.isNullOrBlank()
}

/**
 * Returns the user agents to solve a challenge with, in order.
 *
 * Cloudflare sees that the WebView isn't the browser that a desktop, iPhone or Firefox user agent claims, and asks the
 * user to prove they are human. The challenge is then solved as the Android Chrome the WebView is instead. The
 * source's own still goes first unless it [isSourceRefused], as the site may answer an Android one with another page.
 *
 * @param source the user agent of the source's request.
 * @param sent the one the challenged request was sent with. If it's neither of the others, an interceptor the source
 * added set it after this one ran, and would do so again: a clearance earned with another one wouldn't work.
 */
internal fun challengeUserAgents(
    source: String?,
    sent: String?,
    android: String,
    isSourceRefused: Boolean,
): List<String?> = when {
    isAndroidChrome(source) || (sent != source && sent != android) -> listOf(sent)
    isSourceRefused -> listOf(android)
    else -> listOf(source, android)
}

/**
 * Sends the [request], and again with the user agent that [fallbackUserAgent] returns for its response, if any. The
 * request's own user agent goes first because the site may not challenge every page, and may answer another user agent
 * with a page the source can't read. It is also the one a clearance earned in the WebView screen works with.
 */
internal fun Interceptor.Chain.proceed(
    request: Request,
    fallbackUserAgent: (Response) -> String?,
): Response {
    val response = proceed(request)
    val userAgent = fallbackUserAgent(response) ?: return response
    // An interceptor the source added runs after this one and replaced the user agent. It would do so again.
    if (response.request.header("User-Agent") != request.header("User-Agent")) return response
    response.close()
    return proceed(request.withUserAgent(userAgent))
}

/** Replaces the user agent, along with the client hints a source set to match its own. */
internal fun Request.withUserAgent(userAgent: String?): Request {
    if (userAgent == null || userAgent == header("User-Agent")) return this
    val builder = newBuilder().header("User-Agent", userAgent)
    headers.names()
        .filter { it.startsWith("Sec-CH-UA", ignoreCase = true) }
        .forEach(builder::removeHeader)
    return builder.build()
}
// KMK <--
