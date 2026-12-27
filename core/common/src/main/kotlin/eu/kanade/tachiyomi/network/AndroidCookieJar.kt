package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

class AndroidCookieJar : CookieJar {

    private val manager = CookieManager.getInstance()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val urlString = url.toString()

        cookies.forEach { manager.setCookie(urlString, it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        return get(url)
    }

    fun get(url: HttpUrl): List<Cookie> {
        val cookies = manager.getCookie(url.toString())

        return if (cookies != null && cookies.isNotEmpty()) {
            cookies.split(";").mapNotNull { Cookie.parse(url, it) }
        } else {
            emptyList()
        }
    }

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
        val urlString = url.toString()
        val cookies = manager.getCookie(urlString) ?: return 0

        fun List<String>.filterNames(): List<String> {
            return if (cookieNames != null) {
                this.filter { it in cookieNames }
            } else {
                this
            }
        }

        return cookies.split(";")
            // KMK -->
            // getCookie joins the cookies with "; "
            .map { it.substringBefore("=").trim() }
            // KMK <--
            .filterNames()
            .onEach {
                manager.setCookie(urlString, "$it=;Max-Age=$maxAge")
                // KMK -->
                // A positive maxAge would create these cookies rather than delete them
                if (maxAge <= 0) expireOnSite(url, it, maxAge)
                // KMK <--
            }
            .count()
    }

    // KMK -->
    /**
     * A cookie is only replaced by one with the same name, domain and path, and the one above is a host-only cookie on
     * the url's own path. Sites set cookies like `cf_clearance` on their domain and the root path, so also expire the
     * name there, on the url's host and each parent domain up to the site's. Cloudflare also partitions its clearance,
     * and a partitioned cookie is only replaced by another partitioned one.
     */
    private fun expireOnSite(url: HttpUrl, name: String, maxAge: Int) {
        val urlString = url.toString()
        val attributes = "Max-Age=$maxAge;Path=/" + if (url.isHttps) ";Secure" else ""
        fun expire(domain: String) {
            manager.setCookie(urlString, "$name=;$attributes$domain")
            // Only a secure cookie can be partitioned
            if (url.isHttps) manager.setCookie(urlString, "$name=;$attributes$domain;SameSite=None;Partitioned")
        }
        expire(domain = "")

        val siteDomain = url.topPrivateDomain() ?: return
        var domain = url.host
        while (true) {
            expire(domain = ";Domain=$domain")
            if (domain == siteDomain || '.' !in domain) break
            domain = domain.substringAfter('.')
        }
    }
    // KMK <--

    fun removeAll() {
        manager.removeAllCookies {}
    }
}
