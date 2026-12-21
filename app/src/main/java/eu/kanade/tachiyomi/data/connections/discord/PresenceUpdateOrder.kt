// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import java.util.concurrent.atomic.AtomicLong

/**
 * Keeps a presence update that takes long to prepare from replacing a newer one.
 *
 * An update gets its number from [next] when it's requested, and is only shown if [tryApply] allows it.
 * An update that is never shown, because it has no data yet for example, doesn't hold back older ones.
 */
internal class PresenceUpdateOrder {
    private val lastRequested = AtomicLong()
    private val lastApplied = AtomicLong()

    fun next(): Long = lastRequested.incrementAndGet()

    /** Returns false if an update requested after [update] was already applied. */
    fun tryApply(update: Long): Boolean = lastApplied.accumulateAndGet(update, ::maxOf) == update
}
// KMK <--
