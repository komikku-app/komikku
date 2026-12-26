package eu.kanade.domain.track.interactor

import eu.kanade.domain.download.interactor.RemoveReadChaptersFromDownloadQueue
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.toChapterUpdate
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track
import kotlin.math.max

class SyncChapterProgressWithTrack(
    private val updateChapter: UpdateChapter,
    private val insertTrack: InsertTrack,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    // KMK -->
    private val removeReadChaptersFromDownloadQueue: RemoveReadChaptersFromDownloadQueue? = null,
    // KMK <--
) {
    /**
     * Sync chapter progress with the [EnhancedTracker]
     */
    suspend fun await(
        mangaId: Long,
        remoteTrack: Track,
        tracker: Tracker,
    ): Int? {
        if (tracker !is EnhancedTracker) {
            return null
        }
        // KMK -->
        return sync(mangaId, remoteTrack, tracker)
    }

    /**
     * Sync chapter progress with the all trackers.
     */
    suspend fun sync(
        mangaId: Long,
        remoteTrack: Track,
        tracker: Tracker,
    ): Int? {
        // KMK <--
        // Current chapters in database, sort by source's order because database's order is a mess
        val dbChapters = getChaptersByMangaId.await(mangaId)
            // KMK -->
            .sortedByDescending { it.sourceOrder }
            // KMK <--
            .filter { it.isRecognizedNumber }
            // KMK -->
            // Ignore extra/bonus chapters in both directions without dropping legitimate fractional
            // installments: tracker sync must not mark skipped extras as read, and a read extra must
            // not interrupt or advance reading progress.
            .filter { !it.isExtraOrBonus }
            // KMK <--

        val sortedChapters = dbChapters
            .sortedBy { it.chapterNumber }

        // KMK -->
        var lastCheckChapter: Double
        var checkingChapter = 0.0

        /**
         * Chapters to update to follow tracker: only continuous incremental chapters
         * any abnormal chapter number will stop it from updating read status further.
         * Some mangas has name such as Volume 2 Chapter 1 which will corrupt the order
         * if we sort by chapterNumber.
         */
        val chaptersToMarkRead = dbChapters
            .takeWhile { chapter ->
                lastCheckChapter = checkingChapter
                checkingChapter = chapter.chapterNumber
                chapter.chapterNumber >= lastCheckChapter && chapter.chapterNumber <= remoteTrack.lastChapterRead
            }
            .filter { chapter -> !chapter.read }
        val chapterUpdates = chaptersToMarkRead
            .map { it.copy(read = true).toChapterUpdate() }
        // KMK -->
        val newlyReadIds = chaptersToMarkRead.map { it.id }.toSet()
        val alreadyReadChapters = dbChapters.filter { it.read }
        val readChaptersForCleanup = dbChapters
            .map { if (it.read || it.id in newlyReadIds) it.copy(read = true) else it }
            .filter { it.read }
        // KMK <--

        // only take into account continuous reading
        val localLastRead = sortedChapters.takeWhile { it.read }.lastOrNull()?.chapterNumber ?: 0F
        // Tracker will update to latest read chapter
        val lastRead = max(remoteTrack.lastChapterRead, localLastRead.toDouble())
        val updatedTrack = remoteTrack.copy(lastChapterRead = lastRead)

        try {
            // Update Tracker to localLastRead if needed
            if (lastRead > remoteTrack.lastChapterRead) {
                tracker.update(updatedTrack.toDbTrack())
                // update Track in database
                insertTrack.await(updatedTrack)
            }
            // KMK -->
            // Always update local chapters following Tracker even past chapters
            if (chapterUpdates.isNotEmpty() &&
                !tracker.hasNotStartedReading(remoteTrack.status)
            ) {
                updateChapter.awaitAll(chapterUpdates)
                cleanupReadChapters(readChaptersForCleanup)
                return lastRead.toInt()
            }
            // Also retry cleanup for chapters already read from an earlier interrupted sync.
            cleanupReadChapters(alreadyReadChapters)
            // KMK <--
        } catch (e: CancellationException) {
            // KMK -->
            throw e
            // KMK <--
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e)
        }
        // KMK -->
        return null
        // KMK <--
    }

    // KMK -->
    private suspend fun cleanupReadChapters(chapters: List<Chapter>) {
        try {
            removeReadChaptersFromDownloadQueue?.await(chapters)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // The read progress was already saved; cleanup failure must not report the sync as failed.
            logcat(LogPriority.WARN, e)
        }
    }
    // KMK <--
}
