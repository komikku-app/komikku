package eu.kanade.domain.track.interactor

import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.tachiyomi.data.track.DeletableTracker
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.model.Track

class DeleteRemoteTrack(
    private val getTracks: GetTracks,
) {

    /**
     * Deletes [track], which was removed from the app before, from the user's list on [tracker].
     *
     * It waits for the requests that were started earlier, as most trackers would add the entry again when one of them
     * arrives after the deletion. An entry the user registered again meanwhile stays on the list.
     */
    suspend fun await(track: Track, tracker: DeletableTracker) {
        TrackRequestLock.of(track.mangaId, track.trackerId).withLock {
            val isTrackedAgain = getTracks.await(track.mangaId).any { it.isSameEntryAs(track.copy(id = -1L)) }
            if (!isTrackedAgain) tracker.delete(track)
        }
    }
}
