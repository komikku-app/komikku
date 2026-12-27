// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class DiscordThumbnailCacheTest {

    private var requests = 0

    /** Like discordScope: a failed request must not fail the others. */
    private fun TestScope.cache(maxSize: Int = 50) =
        DiscordThumbnailCache(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)), maxSize)

    private suspend fun DiscordThumbnailCache.thumbnail(coverUrl: String, answer: String? = "mp:external/$coverUrl") =
        get(coverUrl) {
            requests++
            answer
        }

    @Test
    fun `a cover is only asked for once`() = runTest {
        val cache = cache()

        cache.thumbnail("a") shouldBe "mp:external/a"
        cache.thumbnail("a") shouldBe "mp:external/a"

        requests shouldBe 1
    }

    @Test
    fun `callers asking at the same time share one request`() = runTest {
        val cache = cache()
        val answer = CompletableDeferred<String>()

        val callers = List(2) {
            async {
                cache.get("a") {
                    requests++
                    answer.await()
                }
            }
        }
        runCurrent()
        answer.complete("mp:external/a")

        callers.awaitAll() shouldBe listOf("mp:external/a", "mp:external/a")
        requests shouldBe 1
    }

    @Test
    fun `a refused request is made again next time`() = runTest {
        val cache = cache()

        cache.thumbnail("a", answer = null) shouldBe null
        cache.thumbnail("a") shouldBe "mp:external/a"

        requests shouldBe 2
    }

    @Test
    fun `a failed request is made again next time`() = runTest {
        val cache = cache()

        shouldThrow<IllegalStateException> {
            cache.get("a") { throw IllegalStateException("Network error") }
        }
        cache.thumbnail("a") shouldBe "mp:external/a"

        requests shouldBe 1
    }

    @Test
    fun `a cancelled caller doesn't cancel the request for the others`() = runTest {
        val cache = cache()
        val answer = CompletableDeferred<String>()
        val request: suspend () -> String = {
            requests++
            answer.await()
        }

        val cancelled = async { cache.get("a", request) }
        val waiting = async { cache.get("a", request) }
        runCurrent()
        cancelled.cancel()
        runCurrent()
        answer.complete("mp:external/a")

        waiting.await() shouldBe "mp:external/a"
        cache.thumbnail("a") shouldBe "mp:external/a"
        requests shouldBe 1
    }

    @Test
    fun `a caller cancelled just as the request succeeds doesn't drop the address`() = runTest {
        // The request finishes at once when answered, while the caller resumes only when the test lets it
        val cache = DiscordThumbnailCache(CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler)), 50)
        val answer = CompletableDeferred<String>()

        val caller = async {
            cache.get("a") {
                requests++
                answer.await()
            }
        }
        runCurrent()
        answer.complete("mp:external/a")
        // The request has succeeded, but the caller hasn't resumed yet
        caller.cancel()
        runCurrent()

        cache.thumbnail("a") shouldBe "mp:external/a"
        requests shouldBe 1
    }

    @Test
    fun `the cover used longest ago is dropped when it's full`() = runTest {
        val cache = cache(maxSize = 2)

        cache.thumbnail("a")
        cache.thumbnail("b")
        cache.thumbnail("a")
        cache.thumbnail("c")
        requests shouldBe 3

        cache.thumbnail("a")
        requests shouldBe 3
        cache.thumbnail("b")
        requests shouldBe 4
    }
}
// KMK <--
