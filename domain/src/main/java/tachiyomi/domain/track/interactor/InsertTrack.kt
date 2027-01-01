package tachiyomi.domain.track.interactor

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository

class InsertTrack(
    private val trackRepository: TrackRepository,
) {

    suspend fun await(track: Track) {
        try {
            trackRepository.insert(track)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }

    suspend fun awaitAll(tracks: List<Track>) {
        try {
            trackRepository.insertAll(tracks)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }

    // KMK -->
    /**
     * Registers an entry the user didn't pick, such as the result of a lookup: an entry its tracker already has for the
     * manga is kept, unless it has the status [replaceableStatus].
     *
     * @return whether [track] was stored. Also false when the database fails.
     */
    suspend fun awaitIfNotTracked(track: Track, replaceableStatus: Long? = null): Boolean {
        return try {
            trackRepository.insertIfNotTracked(track, replaceableStatus)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            false
        }
    }

    /**
     * Writes an entry back after a request for it, unless it was removed or replaced by another one meanwhile.
     *
     * @return whether [track] was stored. Also false when the database fails.
     */
    suspend fun awaitIfStillTracked(track: Track): Boolean {
        return try {
            trackRepository.updateIfStillTracked(track)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            false
        }
    }
    // KMK <--
}
