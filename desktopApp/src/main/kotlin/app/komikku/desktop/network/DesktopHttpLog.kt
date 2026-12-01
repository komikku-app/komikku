package app.komikku.desktop.network

import app.komikku.desktop.compat.DesktopLog
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Network interceptor of the desktop HTTP client: from SY's "Extra" log level on ([DesktopLog.DEBUG]; "Extreme" is
 * verbose), logs each request as it is sent (method, URL, protocol, headers, including those OkHttp adds: user agent,
 * cookies, encoding) and its response (code, message, time, headers), like Android's `NetworkHelper`, which adds
 * OkHttp's logging interceptor at the headers level from "Extra" on (INSTRUCTION 021, F3). Desktop writes it to the
 * log file, so the values of [REDACTED] headers are replaced. The level is read at each request, so a level set
 * during a session applies to the client already built.
 */
class DesktopHttpLog : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!DesktopLog.isLoggable(DesktopLog.DEBUG)) return chain.proceed(request)

        val protocol = chain.connection()?.protocol()?.let { " $it" }.orEmpty()
        val body = request.body?.let { body -> " (${body.contentType() ?: "no type"}, ${body.contentLength()} bytes)" }.orEmpty()
        DesktopLog.log(DesktopLog.DEBUG, TAG, "--> ${request.method} ${request.url}$protocol$body${request.headers.format()}")

        val start = System.nanoTime()
        val response = try {
            chain.proceed(request)
        } catch (e: Exception) {
            DesktopLog.log(DesktopLog.DEBUG, TAG, "<-- HTTP FAILED ${request.method} ${request.url}: $e")
            throw e
        }
        val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        val message = response.message.let { if (it.isEmpty()) "" else " $it" }
        DesktopLog.log(
            DesktopLog.DEBUG,
            TAG,
            "<-- ${response.code}$message ${response.request.method} ${response.request.url} ($millis ms)" +
                response.headers.format(),
        )
        return response
    }

    private fun Headers.format(): String = buildString {
        for (i in 0 until size) {
            val value = if (REDACTED.any { it.equals(name(i), ignoreCase = true) }) "██" else value(i)
            append("\n    ").append(name(i)).append(": ").append(value)
        }
    }

    companion object {
        const val TAG = "HttpLog"

        /** Headers whose values are secrets (sessions, tokens). */
        val REDACTED = setOf("Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie")
    }
}
