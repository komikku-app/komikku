package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Catches any uncaught exceptions from later in the chain and rethrows as a non-fatal
 * IOException to avoid catastrophic failure.
 *
 * This should be the first interceptor in the client.
 *
 * See https://square.github.io/okhttp/4.x/okhttp/okhttp3/-interceptor/
 */
class UncaughtExceptionInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        return try {
            chain.proceed(chain.request())
            // KMK -->
            // Throwable, not Exception: for an enqueued call, OkHttp fails the call and then rethrows anything but an
            // IOException on its own thread, so an Error from an extension's interceptor (TODO(), a class missing from
            // the app) crashed the app even where the caller catches it
        } catch (e: Throwable) {
            // KMK <--
            if (e is IOException) {
                throw e
            } else {
                throw IOException(e)
            }
        }
    }
}
