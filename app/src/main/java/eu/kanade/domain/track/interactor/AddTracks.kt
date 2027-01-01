package eu.kanade.domain.track.interactor

import android.app.Application
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.domain.track.model.Track as DomainTrack

class AddTracks(
    private val insertTrack: InsertTrack,
    private val syncChapterProgressWithTrack: SyncChapterProgressWithTrack,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val trackerManager: TrackerManager,
    // KMK -->
    private val getTracks: GetTracks,
    // KMK <--
) {

    // KMK -->
    /**
     * @param replaceExisting whether to replace an entry [tracker] already has for the manga. Pass false when the user
     * didn't pick [item] themselves, so that it can't replace an entry registered while it was being looked up.
     */
    // KMK <--
    // TODO: update all trackers based on common data
    suspend fun bind(
        tracker: Tracker,
        item: Track,
        mangaId: Long,
        // KMK -->
        replaceExisting: Boolean = true,
        // KMK <--
    ) = withNonCancellableContext {
        withIOContext {
            // KMK -->
            // After the requests before it: one of them may still have to delete the same entry from the tracker
            var track = TrackRequestLock.of(mangaId, tracker.id).withLock {
                if (!replaceExisting && isTracked(tracker, mangaId)) return@withIOContext

                tracker.bind(item, hasReadChapters = getChaptersByMangaId.await(mangaId).any { it.read })
                // KMK <--

                val track = item.toDomainTrack(idRequired = false) ?: return@withIOContext

                // KMK -->
                if (replaceExisting) {
                    // KMK <--
                    insertTrack.await(track)
                    // KMK -->
                } else if (!insertTrack.awaitIfNotTracked(track)) {
                    // Binding goes over the network, so another entry may have been registered meanwhile
                    // The item stays in the user's list on the tracker, as it may have been there before
                    return@withIOContext
                }
                track
            }
            // KMK <--

            val allChapters = getChaptersByMangaId.await(mangaId)
            val hasReadChapters = allChapters.any { it.read }

            // TODO: merge into [SyncChapterProgressWithTrack]?
            // Update chapter progress if newer chapters marked read locally
            if (hasReadChapters) {
                val latestLocalReadChapterNumber = allChapters
                    .sortedBy { it.chapterNumber }
                    .takeWhile { it.read }
                    .lastOrNull()
                    ?.chapterNumber ?: -1.0

                if (latestLocalReadChapterNumber > track.lastChapterRead) {
                    /* KMK -->
                    // This code causes issue NOT settings remote-track's status
                    track = track.copy(
                        lastChapterRead = latestLocalReadChapterNumber,
                    )
                    KMK <-- */
                    // KMK -->
                    // A chapter read while the entry was added may have been sent already
                    tracker.setRemoteLastChapterRead(
                        track.toDbTrack(),
                        latestLocalReadChapterNumber.toInt(),
                        onlyRaise = true,
                    )
                        .toDomainTrack(idRequired = false)
                        ?.let { track = it }
                    // KMK <--
                }

                if (track.startDate <= 0) {
                    val firstReadChapterDate = Injekt.get<GetHistory>().await(mangaId)
                        .mapNotNull { it.readAt?.takeIf { readAt -> readAt.time > 0 } }
                        .minOrNull()

                    firstReadChapterDate?.let {
                        val startDate = firstReadChapterDate.time
                        track = track.copy(
                            startDate = startDate,
                        )
                        tracker.setRemoteStartDate(track.toDbTrack(), startDate)
                    }
                }
            }

            /* KMK --> */ syncChapterProgress(mangaId, track, tracker) /* KMK <-- */
                // KMK -->
                ?.let {
                    val context = Injekt.get<Application>()
                    withUIContext {
                        context.toast(context.stringResource(KMR.strings.sync_progress_from_trackers_up_to_chapter, it))
                    }
                }
            // KMK <--
        }
    }

    // KMK -->
    private suspend fun isTracked(tracker: Tracker, mangaId: Long): Boolean {
        return getTracks.await(mangaId).any { it.trackerId == tracker.id }
    }

    /** Syncs with the entry as it is stored now: another request may have changed it since [track] was registered. */
    private suspend fun syncChapterProgress(mangaId: Long, track: DomainTrack, tracker: Tracker): Int? {
        return TrackRequestLock.of(mangaId, tracker.id).withLock {
            getTracks.await(mangaId)
                .find { it.isSameEntryAs(track) }
                ?.let { syncChapterProgressWithTrack.await(mangaId, it, tracker) }
        }
    }
    // KMK <--

    suspend fun bindEnhancedTrackers(manga: Manga, source: Source) = withNonCancellableContext {
        withIOContext {
            trackerManager.loggedInTrackers()
                .filterIsInstance<EnhancedTracker>()
                .filter { it.accept(source) }
                .forEach { service ->
                    try {
                        service.match(manga)?.let { track ->
                            track.manga_id = manga.id
                            // KMK -->
                            TrackRequestLock.of(manga.id, (service as Tracker).id).withLock {
                                // KMK <--
                                service.bind(track)
                                insertTrack.await(track.toDomainTrack(idRequired = false)!!)
                                // KMK -->
                            }
                            // KMK <--

                            /* KMK --> */ syncChapterProgress /* KMK <-- */(
                                manga.id,
                                track.toDomainTrack(idRequired = false)!!,
                                service,
                            )
                                // KMK -->
                                ?.let {
                                    val context = Injekt.get<Application>()
                                    withUIContext {
                                        context.toast(context.stringResource(KMR.strings.sync_progress_from_trackers_up_to_chapter, it))
                                    }
                                }
                            // KMK <--
                        }
                    } catch (e: Exception) {
                        logcat(
                            LogPriority.WARN,
                            e,
                        ) { "Could not match manga: ${manga.title} with service $service" }
                    }
                }
        }
    }
}
