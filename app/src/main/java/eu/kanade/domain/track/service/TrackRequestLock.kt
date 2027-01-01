package eu.kanade.domain.track.service

import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap

/**
 * Lets the requests for one tracked entry run one after another.
 *
 * Each of them writes the whole track back at the end, so two at the same time would undo each other's changes. A
 * request has to read the entry again once it holds the lock, as the one before it may have changed it.
 *
 * The locks can't be taken twice by the same coroutine.
 */
object TrackRequestLock {

    // Never removed: there are only as many as entries used since the app started
    private val locks = ConcurrentHashMap<Pair<Long, Long>, Mutex>()

    fun of(mangaId: Long, trackerId: Long): Mutex = locks.getOrPut(mangaId to trackerId) { Mutex() }
}
