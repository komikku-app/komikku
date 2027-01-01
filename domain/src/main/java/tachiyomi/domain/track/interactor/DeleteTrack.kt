package tachiyomi.domain.track.interactor

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.track.repository.TrackRepository

class DeleteTrack(
    private val trackRepository: TrackRepository,
) {

    // KMK -->
    /**
     * @return false when the database fails, so the track is still there.
     */
    // KMK <--
    suspend fun await(mangaId: Long, trackerId: Long): /* KMK --> */ Boolean /* KMK <-- */ {
        return try {
            trackRepository.delete(mangaId, trackerId)
            // KMK -->
            true
            // KMK <--
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            // KMK -->
            false
            // KMK <--
        }
    }
}
