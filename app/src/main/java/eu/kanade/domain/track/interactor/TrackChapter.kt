package eu.kanade.domain.track.interactor

import android.content.Context
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.DelayedTrackingUpdateJob
import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.mdlist.MdList
import exh.md.utils.FollowStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track

class TrackChapter(
    private val getTracks: GetTracks,
    private val trackerManager: TrackerManager,
    private val insertTrack: InsertTrack,
    private val delayedTrackingStore: DelayedTrackingStore,
) {

    /**
     * Fetches updated tracking data from all logged in trackers.
     * Then update chapter progress to all trackers.
     * This does not update local chapters' read status.
     */
    suspend fun await(
        context: Context,
        mangaId: Long,
        chapterNumber: Double,
        setupJobOnFailure: Boolean = true,
        // KMK -->
        // Only send the chapter that waits in the queue for this track, if it still does, instead of [chapterNumber]
        trackId: Long? = null,
        // KMK <--
    ) {
        withNonCancellableContext {
            val tracks = getTracks.await(mangaId)
                // KMK -->
                .filter { trackId == null || it.id == trackId }
            // KMK <--
            if (tracks.isEmpty()) return@withNonCancellableContext

            tracks.map { /* KMK --> */ storedTrack /* KMK <-- */ ->
                async {
                    runCatching {
                        // KMK -->
                        TrackRequestLock.of(mangaId, storedTrack.trackerId).withLock {
                            val (track, newChapterNumber) = readAgain(storedTrack, chapterNumber, trackId)
                                ?: return@runCatching
                            // KMK <--
                            val service = trackerManager.get(track.trackerId)
                            if (
                                service == null ||
                                !service.isLoggedIn ||
                                /* KMK --> */ newChapterNumber /* KMK <-- */ <= track.lastChapterRead /* SY --> */ ||
                                (service is MdList && track.status == FollowStatus.UNFOLLOWED.long)/* SY <-- */
                            ) {
                                return@runCatching
                            }

                            try {
                                val updatedTrack = service.refresh(track.toDbTrack())
                                    .toDomainTrack(idRequired = true)!!
                                    .copy(lastChapterRead = /* KMK --> */ newChapterNumber /* KMK <-- */)
                                service.update(updatedTrack.toDbTrack(), true)
                                // KMK -->
                                // Otherwise another entry may have the row ID now, with its own chapter waiting
                                if (insertTrack.awaitIfStillTracked(updatedTrack)) {
                                    // A later chapter that failed before this one still has to be sent
                                    delayedTrackingStore.removeUpTo(track.id, newChapterNumber.toFloat())
                                }
                                // KMK <--
                            } catch (e: Exception) {
                                // KMK -->
                                // Removed or replaced meanwhile: the next entry added can get the same row ID, and would
                                // receive the chapter
                                if (getTracks.awaitOne(track.id)?.isSameEntryAs(track) != true) throw e
                                // KMK <--
                                delayedTrackingStore.add(track.id, /* KMK --> */ newChapterNumber /* KMK <-- */)
                                if (setupJobOnFailure) {
                                    DelayedTrackingUpdateJob.setupTask(context)
                                }
                                throw e
                            }
                        }
                    }
                }
            }
                .awaitAll()
                .mapNotNull { it.exceptionOrNull() }
                .forEach { logcat(LogPriority.WARN, it) }
        }
    }

    // KMK -->
    /**
     * Reads the entry and the chapter to send again, as another request may have changed them while this one waited.
     *
     * @return null if the entry is gone, or the chapter no longer waits in the queue for [trackId].
     */
    private suspend fun readAgain(storedTrack: Track, chapterNumber: Double, trackId: Long?): Pair<Track, Double>? {
        val track = getTracks.await(storedTrack.mangaId)
            .find { it.trackerId == storedTrack.trackerId && (trackId == null || it.id == trackId) }
        // An edit may have dropped it, or a later chapter may have been queued
        val newChapterNumber = if (trackId == null) chapterNumber else delayedTrackingStore.get(trackId)?.toDouble()
        return if (track != null && newChapterNumber != null) track to newChapterNumber else null
    }
    // KMK <--
}
