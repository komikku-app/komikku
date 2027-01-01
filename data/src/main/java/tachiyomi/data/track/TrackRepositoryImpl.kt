package tachiyomi.data.track

import kotlinx.coroutines.flow.Flow
import tachiyomi.data.Database
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository

class TrackRepositoryImpl(
    private val handler: DatabaseHandler,
) : TrackRepository {

    override suspend fun getTrackById(id: Long): Track? {
        return handler.awaitOneOrNull { manga_syncQueries.getTrackById(id, TrackMapper::mapTrack) }
    }

    // SY -->
    override suspend fun getTracks(): List<Track> {
        return handler.awaitList {
            manga_syncQueries.getTracks(TrackMapper::mapTrack)
        }
    }

    override suspend fun getTracksByMangaIds(mangaIds: List<Long>): List<Track> {
        return handler.awaitList {
            manga_syncQueries.getTracksByMangaIds(mangaIds, TrackMapper::mapTrack)
        }
    }
    // SY <--

    override suspend fun getTracksByMangaId(mangaId: Long): List<Track> {
        return handler.awaitList {
            manga_syncQueries.getTracksByMangaId(mangaId, TrackMapper::mapTrack)
        }
    }

    override fun getTracksAsFlow(): Flow<List<Track>> {
        return handler.subscribeToList {
            manga_syncQueries.getTracks(TrackMapper::mapTrack)
        }
    }

    override fun getTracksByMangaIdAsFlow(mangaId: Long): Flow<List<Track>> {
        return handler.subscribeToList {
            manga_syncQueries.getTracksByMangaId(mangaId, TrackMapper::mapTrack)
        }
    }

    override suspend fun delete(mangaId: Long, trackerId: Long) {
        handler.await {
            manga_syncQueries.delete(
                mangaId = mangaId,
                syncId = trackerId,
            )
        }
    }

    override suspend fun insert(track: Track) {
        insertValues(track)
    }

    override suspend fun insertAll(tracks: List<Track>) {
        insertValues(*tracks.toTypedArray())
    }

    // KMK -->
    // Both check and write in one transaction, so that no other write gets in between. A failed read throws instead of
    // counting as no entry.
    override suspend fun insertIfNotTracked(track: Track, replaceableStatus: Long?): Boolean {
        return handler.await(inTransaction = true) {
            val existing = getTrack(track.mangaId, track.trackerId)
            val canInsert = existing == null || existing.status == replaceableStatus
            if (canInsert) insertValues(track)
            canInsert
        }
    }

    override suspend fun updateIfStillTracked(track: Track): Boolean {
        return handler.await(inTransaction = true) {
            val existing = getTrack(track.mangaId, track.trackerId)
            val canUpdate = existing != null && existing.isSameEntryAs(track)
            if (canUpdate) {
                manga_syncQueries.update(
                    mangaId = track.mangaId,
                    syncId = track.trackerId,
                    mediaId = track.remoteId,
                    libraryId = track.libraryId,
                    title = track.title,
                    lastChapterRead = track.lastChapterRead,
                    totalChapter = track.totalChapters,
                    status = track.status,
                    score = track.score,
                    trackingUrl = track.remoteUrl,
                    startDate = track.startDate,
                    finishDate = track.finishDate,
                    private = track.private,
                    // Not the track's own ID: one that was just registered doesn't have it yet
                    id = existing.id,
                )
            }
            canUpdate
        }
    }

    private fun Database.getTrack(mangaId: Long, trackerId: Long): Track? {
        return manga_syncQueries.getTracksByMangaId(mangaId, TrackMapper::mapTrack)
            .executeAsList()
            .find { it.trackerId == trackerId }
    }
    // KMK <--

    private suspend fun insertValues(vararg tracks: Track) {
        handler.await(inTransaction = true) {
            tracks.forEach { mangaTrack ->
                manga_syncQueries.insert(
                    mangaId = mangaTrack.mangaId,
                    syncId = mangaTrack.trackerId,
                    remoteId = mangaTrack.remoteId,
                    libraryId = mangaTrack.libraryId,
                    title = mangaTrack.title,
                    lastChapterRead = mangaTrack.lastChapterRead,
                    totalChapters = mangaTrack.totalChapters,
                    status = mangaTrack.status,
                    score = mangaTrack.score,
                    remoteUrl = mangaTrack.remoteUrl,
                    startDate = mangaTrack.startDate,
                    finishDate = mangaTrack.finishDate,
                    private = mangaTrack.private,
                )
            }
        }
    }
}
