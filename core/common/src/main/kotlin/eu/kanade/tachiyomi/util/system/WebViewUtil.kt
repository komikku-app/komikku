package eu.kanade.tachiyomi.util.system

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import exh.log.xLogE
import kotlinx.coroutines.suspendCancellableCoroutine
import logcat.LogPriority
import okhttp3.Headers
import tachiyomi.core.common.util.system.logcat
import java.util.Locale
import kotlin.coroutines.resume

object WebViewUtil {
    private const val CHROME_PACKAGE = "com.android.chrome"
    private const val YOUTUBE_FOR_TV_PACKAGE = "com.google.android.youtube.tv"
    private const val SYSTEM_SETTINGS_PACKAGE = "com.android.settings"

    const val MINIMUM_WEBVIEW_VERSION = 118

    private const val MINIMUM_USER_AGENT_CHROME_VERSION = 149

    fun getDefaultUserAgent(): String {
        val webViewVersion = try {
            WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull()
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
            null
        }
        val chromeVersion = maxOf(webViewVersion ?: 0, MINIMUM_USER_AGENT_CHROME_VERSION)
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$chromeVersion.0.0.0 Mobile Safari/537.36"
    }

    /**
     * Uses the WebView's user agent string to create something similar to what Chrome on Android
     * would return.
     *
     * Example of WebView user agent string:
     *   Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230901.001; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36
     *
     * Example of Chrome on Android:
     *   Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/116.0.0.0 Mobile Safari/537.3
     */
    fun getInferredUserAgent(context: Context): String {
        return WebView(context)
            .getDefaultUserAgentString()
            .replace("; Android .*?\\)".toRegex(), "; Android 10; K)")
            .replace("Version/.* Chrome/".toRegex(), "Chrome/")
    }

    fun getVersion(context: Context): String {
        val webView = WebView.getCurrentWebViewPackage() ?: return "how did you get here?"
        val pm = context.packageManager
        val label = webView.applicationInfo!!.loadLabel(pm)
        val version = webView.versionName
        return "$label $version"
    }

    fun supportsWebView(context: Context): Boolean {
        try {
            // May throw android.webkit.WebViewFactory$MissingWebViewPackageException if WebView
            // is not installed
            CookieManager.getInstance()
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
            return false
        }

        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_WEBVIEW)
    }

    fun spoofedPackageName(context: Context): String {
        return runCatching { context.packageManager.getPackageInfo(CHROME_PACKAGE, 0) }
            .recoverCatching { context.packageManager.getPackageInfo(SYSTEM_SETTINGS_PACKAGE, 0) }
            .recoverCatching { context.packageManager.getPackageInfo(YOUTUBE_FOR_TV_PACKAGE, 0) }
            .fold(
                onSuccess = { it.packageName },
                onFailure = {
                    context.packageManager.getInstalledPackages(0)
                        .random().packageName
                },
            )
    }
}

fun WebView.isOutdated(): Boolean {
    return getWebViewMajorVersion() < WebViewUtil.MINIMUM_WEBVIEW_VERSION
}

suspend fun WebView.getHtml(): String = suspendCancellableCoroutine {
    evaluateJavascript("document.documentElement.outerHTML") { html -> it.resume(html) }
}

@SuppressLint("SetJavaScriptEnabled")
fun WebView.setDefaultSettings() {
    with(settings) {
        javaScriptEnabled = true
        domStorageEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        cacheMode = WebSettings.LOAD_DEFAULT

        // Handle popups properly
        setSupportMultipleWindows(true)

        // Allow zooming
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
    }

    CookieManager.getInstance().acceptThirdPartyCookies(this)
}

/**
 * Sets the user agent along with the matching user agent metadata, which Chromium uses to populate
 * the `Sec-CH-UA` client hints. Without this the hints keep advertising the real WebView brand and
 * version, contradicting the spoofed user agent.
 */
fun WebView.setUserAgent(userAgent: String) {
    settings.userAgentString = userAgent

    if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return

    val versionMatch = CHROME_VERSION_REGEX.find(userAgent)
        // KMK -->
        ?: return setNonChromeClientHints(userAgent)
    // KMK <--
    val majorVersion = versionMatch.groupValues[1]
    val fullVersion = majorVersion + versionMatch.groupValues[2].ifEmpty { ".0.0.0" }

    try {
        val metadata = WebSettingsCompat.getUserAgentMetadata(settings)
        // Chrome reduces the user agent to "<major>.0.0.0", but its client hints keep the exact version
        val hintFullVersion = metadata.fullVersion?.takeIf { it.substringBefore('.') == majorVersion } ?: fullVersion
        val brandVersionList = chromeBrandVersions(majorVersion.toInt(), hintFullVersion).map { (brand, major, full) ->
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand(brand)
                .setMajorVersion(major)
                .setFullVersion(full)
                .build()
        }

        WebSettingsCompat.setUserAgentMetadata(
            settings,
            UserAgentMetadata.Builder(metadata)
                .setBrandVersionList(brandVersionList)
                .setFullVersion(hintFullVersion)
                // KMK -->
                .setDevice(userAgent)
                // KMK <--
                .build(),
        )
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Failed to set user agent metadata" }
    }
}

// KMK -->
/**
 * Firefox and Safari send no client hints, but a WebView can't be told to send none: an empty brand list brings its own
 * brands back. Keep only the meaningless GREASE brand it adds to them, so that the hints don't name Chromium.
 */
private fun WebView.setNonChromeClientHints(userAgent: String) {
    try {
        val metadata = WebSettingsCompat.getUserAgentMetadata(settings)
        val greaseBrands = metadata.brandVersionList.filter { it.brand != WEBVIEW_BRAND && it.brand != CHROMIUM_BRAND }
        val builder = UserAgentMetadata.Builder(metadata)
            .setDevice(userAgent)
            // Blank as without any metadata of ours, or a site could ask for the real ones
            .setPlatformVersion("")
            .setModel("")
            .setArchitecture("")
            .setBitness(UserAgentMetadata.BITNESS_DEFAULT)
        greaseBrands.firstOrNull()?.let {
            builder.setBrandVersionList(greaseBrands).setFullVersion(it.fullVersion)
        }
        WebSettingsCompat.setUserAgentMetadata(settings, builder.build())
    } catch (e: Exception) {
        xLogE("Failed to set user agent metadata", e)
    }
}

/** Sets the hints about the device, which are otherwise the real one's: an Android phone or tablet. */
private fun UserAgentMetadata.Builder.setDevice(userAgent: String): UserAgentMetadata.Builder {
    val device = ClientHintDevice.of(userAgent) ?: return this

    setMobile(device.isMobile)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS)) {
        val formFactor = when {
            device.isMobile -> UserAgentMetadata.FORM_FACTOR_MOBILE
            device.isDesktop -> UserAgentMetadata.FORM_FACTOR_DESKTOP
            else -> UserAgentMetadata.FORM_FACTOR_TABLET
        }
        setFormFactors(listOf(formFactor))
    }
    // The real version and model fit any Android user agent, as Chrome's own hides both ("Android 10; K")
    if (device.platform == ClientHintDevice.ANDROID) return this

    return setPlatform(device.platform)
        .setPlatformVersion(device.platformVersion)
        .setModel("")
        .setArchitecture(if (device.isDesktop) "x86" else "")
        .setBitness(if (device.isDesktop) 64 else UserAgentMetadata.BITNESS_DEFAULT)
}

/** The device a user agent claims to be, with the platform names and versions Chrome uses in its client hints. */
internal data class ClientHintDevice(
    val platform: String,
    val platformVersion: String,
    val isMobile: Boolean,
) {
    val isDesktop get() = platform != ANDROID && platform != IOS

    companion object {
        const val ANDROID = "Android"
        const val IOS = "iOS"

        /** Returns null if [userAgent] names no platform. */
        fun of(userAgent: String): ClientHintDevice? {
            // The versions are the ones Chrome's user agent is frozen at on each platform
            val (platform, version) = when {
                // Also says Linux
                "Android" in userAgent -> ANDROID to ""
                // Also says "like Mac OS X"
                IOS_REGEX.containsMatchIn(userAgent) -> IOS to ""
                "Windows" in userAgent -> "Windows" to "10.0.0"
                "Macintosh" in userAgent -> "macOS" to "10.15.7"
                "CrOS" in userAgent -> "Chrome OS" to "14541.0.0"
                "Linux" in userAgent -> "Linux" to ""
                else -> return null
            }
            return ClientHintDevice(platform, version, isMobile = "Mobile" in userAgent)
        }

        private val IOS_REGEX = "iPhone|iPad|iPod".toRegex()
    }
}
// KMK <--

fun Headers.toWebViewHeaders(): Map<String, String> {
    return this
        // Keeping unsafe header makes webview throw [net::ERR_INVALID_ARGUMENT]
        .filter { (name, value) ->
            isRequestHeaderSafe(name, value)
        }
        // KMK -->
        // Header names are case-insensitive: merge the spellings of one name, as toMultimap() did
        .groupBy(keySelector = { (name, _) -> name.lowercase(Locale.ENGLISH) }) { (_, value) -> value }
        // KMK <--
        .mapValues { it.value.getOrNull(0).orEmpty() }
}

// Based on [IsRequestHeaderSafe] in
// https://source.chromium.org/chromium/chromium/src/+/main:services/network/public/cpp/header_util.cc
private fun isRequestHeaderSafe(_name: String, _value: String): Boolean {
    val name = _name.lowercase(Locale.ENGLISH)
    val value = _value.lowercase(Locale.ENGLISH)
    if (name in unsafeHeaderNames || name.startsWith("proxy-")) return false
    if (name == "connection" && value == "upgrade") return false
    return true
}
private val unsafeHeaderNames = listOf(
    "content-length", "host", "trailer", "te", "upgrade", "cookie2", "keep-alive", "transfer-encoding", "set-cookie",
    // Renderer is killed if it doesn't match the request initiator
    "origin",
)

/**
 * The brands Chrome [major] sends, as (brand, major version, full version), in Chrome's order. Chromium derives the
 * GREASE brand, its version and the order from the major version (`GenerateBrandVersionList` in
 * components/embedder_support/user_agent_utils.cc), so they can't be the engine's.
 */
internal fun chromeBrandVersions(major: Int, fullVersion: String): List<Triple<String, String, String>> {
    val greaseVersion = GREASED_VERSIONS[major % GREASED_VERSIONS.size]
    val first = GREASEY_CHARS[major % GREASEY_CHARS.size]
    val second = GREASEY_CHARS[(major + 1) % GREASEY_CHARS.size]
    val grease = "Not${first}A${second}Brand"
    val order = BRAND_ORDERS[major % BRAND_ORDERS.size]
    val brands = arrayOfNulls<Triple<String, String, String>>(3)
    brands[order[0]] = Triple(grease, greaseVersion, "$greaseVersion.0.0.0")
    brands[order[1]] = Triple("Chromium", "$major", fullVersion)
    brands[order[2]] = Triple("Google Chrome", "$major", fullVersion)
    return brands.requireNoNulls().toList()
}

private val GREASEY_CHARS = listOf(" ", "(", ":", "-", ".", "/", ")", ";", "=", "?", "_")
private val GREASED_VERSIONS = listOf("8", "99", "24")
private val BRAND_ORDERS = listOf(
    intArrayOf(0, 1, 2),
    intArrayOf(0, 2, 1),
    intArrayOf(1, 0, 2),
    intArrayOf(1, 2, 0),
    intArrayOf(2, 0, 1),
    intArrayOf(2, 1, 0),
)
// KMK -->
// The WebView's own brands, which setNonChromeClientHints drops
private const val WEBVIEW_BRAND = "Android WebView"
private const val CHROMIUM_BRAND = "Chromium"
// KMK <--
private val CHROME_VERSION_REGEX = """Chrome/(\d+)(\.[\d.]+)?""".toRegex()

private fun WebView.getWebViewMajorVersion(): Int {
    val uaRegexMatch = """.*Chrome/(\d+)\..*""".toRegex().matchEntire(getDefaultUserAgentString())
    return if (uaRegexMatch != null && uaRegexMatch.groupValues.size > 1) {
        uaRegexMatch.groupValues[1].toInt()
    } else {
        0
    }
}

// Based on https://stackoverflow.com/a/29218966
private fun WebView.getDefaultUserAgentString(): String {
    val originalUA: String = settings.userAgentString

    // Next call to getUserAgentString() will get us the default
    settings.userAgentString = null
    val defaultUserAgentString = settings.userAgentString

    // Revert to original UA string
    settings.userAgentString = originalUA

    return defaultUserAgentString
}
