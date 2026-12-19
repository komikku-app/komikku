package eu.kanade.tachiyomi.util.upscale

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Replaces a simple Semaphore(1) when you need to give priority to certain
 * requests (visible page) versus others (background prefetch),
 * without however being able to interrupt an ongoing inference: the priority
 * only affects who is served first among the WAITING requests,
 * not on the one that is possibly already running.
 *
 * A plain monitor is used instead of a coroutine Mutex on purpose: the cleanup
 * paths run while the caller may already be cancelled, and Mutex.withLock would
 * throw CancellationException there instead of releasing the slot, jamming the gate.
 */
object UpscalePriorityGate {

    enum class Priority { VISIBLE, PREFETCH }

    private val lock = Any()
    private var slotFree = true
    private val highPriorityQueue = ArrayDeque<CompletableDeferred<Unit>>()
    private val lowPriorityQueue = ArrayDeque<CompletableDeferred<Unit>>()

    /** Must be called while holding [lock]. */
    private fun releaseLocked() {
        while (true) {
            val next = highPriorityQueue.removeFirstOrNull()
                ?: lowPriorityQueue.removeFirstOrNull()
                ?: run {
                    slotFree = true
                    return
                }
            // Skip waiters that are already completed/cancelled instead of handing the slot to nobody.
            if (next.complete(Unit)) return
        }
    }

    suspend fun <T> withPermit(priority: Priority, block: suspend () -> T): T {
        val waiter = CompletableDeferred<Unit>()
        synchronized(lock) {
            if (slotFree) {
                slotFree = false
                waiter.complete(Unit)
            } else if (priority == Priority.VISIBLE) {
                highPriorityQueue.addLast(waiter)
            } else {
                lowPriorityQueue.addLast(waiter)
            }
        }

        try {
            waiter.await() // suspends here, without polling, until it's its turn
        } catch (e: CancellationException) {
            // Cancelled while queued: drop out. If the permit was already handed to us,
            // pass it on so the gate never jams.
            synchronized(lock) {
                val removed = highPriorityQueue.remove(waiter) || lowPriorityQueue.remove(waiter)
                if (!removed && waiter.isCompleted) releaseLocked()
            }
            throw e
        }

        try {
            return block()
        } finally {
            synchronized(lock) { releaseLocked() }
        }
    }
}
