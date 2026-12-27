// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.job

/**
 * Discord's address for each cover, so it's asked for once instead of with every reader update.
 *
 * Callers asking for the same cover at the same time, like the two updates of every pause, share one request.
 * It runs in [scope], so it isn't cancelled with the caller that started it. Only addresses are kept: a request
 * that is refused, for example when the rate limit is reached, or that fails is made again next time.
 */
internal class DiscordThumbnailCache(
    private val scope: CoroutineScope,
    private val maxSize: Int,
) {
    /** By cover URL, the most recently used last. */
    private val requests = object : LinkedHashMap<String, Deferred<String?>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Deferred<String?>>) =
            size > maxSize
    }

    suspend fun get(coverUrl: String, request: suspend () -> String?): String? {
        val deferred = synchronized(requests) {
            // Lazy, so it can't finish and try to drop its entry before it's in the map
            requests.getOrPut(coverUrl) { scope.async(start = CoroutineStart.LAZY) { requestOrForget(coverUrl, request) } }
        }
        return deferred.await()
    }

    /**
     * The request decides whether its entry stays, not the callers: a caller cancelled just as the request succeeded
     * would otherwise drop a good address.
     */
    private suspend fun CoroutineScope.requestOrForget(coverUrl: String, request: suspend () -> String?): String? {
        var thumbnail: String? = null
        try {
            thumbnail = request()
        } finally {
            if (thumbnail == null) synchronized(requests) { requests.remove(coverUrl, coroutineContext.job) }
        }
        return thumbnail
    }
}
// KMK <--
