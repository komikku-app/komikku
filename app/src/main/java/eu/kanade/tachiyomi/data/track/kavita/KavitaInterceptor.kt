package eu.kanade.tachiyomi.data.track.kavita

import eu.kanade.tachiyomi.BuildConfig
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

class KavitaInterceptor(private val kavita: Kavita) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        // KMK -->
        val apiUrl = kavita.api.getApiFromUrl(originalRequest.url.toString())
        // Load this server's token again when it has none yet: its source was missing or not configured, or the
        // token request failed (e.g. timed out) the last time. Only this server is asked, keeping the others' tokens.
        if (kavita.authentications?.getToken(apiUrl).isNullOrEmpty()) {
            kavita.loadOAuth(apiUrl)
        }
        val jwtToken = kavita.authentications?.getToken(apiUrl)
        // Without a token the server only answers 401 (or a hanging one times out again), so fail with a clear error
        if (jwtToken.isNullOrEmpty()) throw IOException("Could not log in to the Kavita server at $apiUrl")
        // KMK <--

        // Add the authorization header to the original request.
        val authRequest = originalRequest.newBuilder()
            .addHeader("Authorization", "Bearer $jwtToken")
            .header("User-Agent", "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()

        return chain.proceed(authRequest)
    }
}
