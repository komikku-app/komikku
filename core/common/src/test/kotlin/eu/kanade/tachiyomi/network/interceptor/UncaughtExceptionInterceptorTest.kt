package eu.kanade.tachiyomi.network.interceptor

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UncaughtExceptionInterceptorTest {

    private val request = Request.Builder().url("https://example.com/").build()

    /** A client like NetworkHelper's, whose later interceptor, like an extension's, throws [error]. */
    private fun client(error: Throwable, dispatcher: Dispatcher = Dispatcher()) = OkHttpClient.Builder()
        .dispatcher(dispatcher)
        .addInterceptor(UncaughtExceptionInterceptor())
        .addInterceptor(Interceptor { throw error })
        .build()

    @Test
    fun `an Error from a later interceptor fails an executed call with an IOException`() {
        // Like an extension calling TODO()
        val error = NotImplementedError("interceptor")

        val failure = shouldThrow<IOException> { client(error).newCall(request).execute() }

        failure.cause shouldBeSameInstanceAs error
    }

    @Test
    fun `an IOException from a later interceptor is thrown as it is`() {
        val error = IOException("offline")

        shouldThrow<IOException> { client(error).newCall(request).execute() } shouldBeSameInstanceAs error
    }

    @Test
    fun `an Error from a later interceptor fails an enqueued call without being rethrown on OkHttp's thread`() {
        val error = NotImplementedError("interceptor")
        // OkHttp rethrows on its dispatcher's thread what isn't an IOException, which crashes the app
        val uncaught = Collections.synchronizedList(mutableListOf<Throwable>())
        val threads = Collections.synchronizedList(mutableListOf<Thread>())
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable).apply {
                setUncaughtExceptionHandler { _, e -> uncaught += e }
                threads += this
            }
        }
        val failure = CompletableFuture<IOException>()

        client(error, Dispatcher(executor)).newCall(request).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    failure.complete(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                }
            },
        )

        failure.get(10, TimeUnit.SECONDS).cause.shouldNotBeNull().shouldBeInstanceOf<NotImplementedError>()
        executor.shutdown()
        executor.awaitTermination(10, TimeUnit.SECONDS)
        // The rethrow would come after the callback, on the same thread: wait for it to end
        threads.toList().forEach { it.join(10_000) }
        uncaught.shouldBeEmpty()
    }
}
