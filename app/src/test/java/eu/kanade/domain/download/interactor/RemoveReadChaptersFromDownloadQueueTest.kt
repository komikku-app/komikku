package eu.kanade.domain.download.interactor

import eu.kanade.tachiyomi.data.download.DownloadManager
import io.mockk.mockk
import io.mockk.coVerify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences

// KMK -->
class RemoveReadChaptersFromDownloadQueueTest {

    private val downloadManager = mockk<DownloadManager>(relaxed = true)

    private fun preferences(markedAsRead: Boolean = false, readSlots: Int = -1): DownloadPreferences {
        val store = InMemoryPreferenceStore(
            sequenceOf(
                InMemoryPreference("pref_remove_after_marked_as_read_key", markedAsRead, false),
                InMemoryPreference("remove_after_read_slots", readSlots, -1),
            ),
        )
        return DownloadPreferences(store)
    }

    private fun chapter(id: Long, read: Boolean) = Chapter.create().copy(id = id, read = read)

    @Test
    fun `does nothing when the setting is off`() = runBlocking<Unit> {
        val interactor = RemoveReadChaptersFromDownloadQueue(downloadManager, preferences())
        interactor.await(listOf(chapter(1, read = true)))

        coVerify(exactly = 0) { downloadManager.removeReadChaptersFromQueue(any()) }
    }

    @Test
    fun `removes only read chapters when marked as read setting is on`() = runBlocking<Unit> {
        val interactor = RemoveReadChaptersFromDownloadQueue(downloadManager, preferences(markedAsRead = true))
        val read = chapter(1, read = true)
        val unread = chapter(2, read = false)

        interactor.await(listOf(read, unread))

        coVerify(exactly = 1) { downloadManager.removeReadChaptersFromQueue(listOf(read)) }
    }

    @Test
    fun `removes only read chapters when after reading delete setting is on`() = runBlocking<Unit> {
        val interactor = RemoveReadChaptersFromDownloadQueue(downloadManager, preferences(readSlots = 0))
        val read = chapter(1, read = true)
        val unread = chapter(2, read = false)

        interactor.await(listOf(read, unread))

        coVerify(exactly = 1) { downloadManager.removeReadChaptersFromQueue(listOf(read)) }
    }
}
// KMK <--
