package eu.kanade.domain.download.interactor

import eu.kanade.tachiyomi.data.download.DownloadManager
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences

/**
 * Removes chapters that were just marked as read from the download queue when the user asked
 * for read chapters to be removed automatically.
 */
class RemoveReadChaptersFromDownloadQueue(
    private val downloadManager: DownloadManager,
    private val downloadPreferences: DownloadPreferences,
) {
    suspend fun await(chapters: List<Chapter>) {
        // KMK -->
        // Remove queued chapters when either automatic read-deletion setting is enabled.
        if (!downloadPreferences.removeAfterMarkedAsRead.get() &&
            downloadPreferences.removeAfterReadSlots.get() < 0
        ) {
            return
        }
        // KMK <--

        val readChapters = chapters.filter { it.read }
        if (readChapters.isEmpty()) return

        downloadManager.removeReadChaptersFromQueue(readChapters)
    }
}
