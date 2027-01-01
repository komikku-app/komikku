package tachiyomi.domain.track.repository

import kotlinx.coroutines.flow.Flow
import tachiyomi.domain.track.model.Track

interface TrackRepository {

    suspend fun getTrackById(id: Long): Track?

    // SY -->
    suspend fun getTracks(): List<Track>

    suspend fun getTracksByMangaIds(mangaIds: List<Long>): List<Track>
    // SY <--

    suspend fun getTracksByMangaId(mangaId: Long): List<Track>

    fun getTracksAsFlow(): Flow<List<Track>>

    fun getTracksByMangaIdAsFlow(mangaId: Long): Flow<List<Track>>

    suspend fun delete(mangaId: Long, trackerId: Long)

    suspend fun insert(track: Track)

    suspend fun insertAll(tracks: List<Track>)

    // KMK -->
    /**
     * Inserts [track] unless its tracker already has an entry for the manga. An entry with the status
     * [replaceableStatus] is replaced all the same.
     *
     * @return whether [track] was inserted.
     */
    suspend fun insertIfNotTracked(track: Track, replaceableStatus: Long? = null): Boolean

    /**
     * Updates the entry [track] was read from, unless it was removed or replaced by another one since.
     *
     * @return whether the entry was updated.
     */
    suspend fun updateIfStillTracked(track: Track): Boolean
    // KMK <--
}
