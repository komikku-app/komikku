package eu.kanade.domain.track.interactor

import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.tachiyomi.data.track.DeletableTracker
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.model.Track

class DeleteRemoteTrackTest {

    private var stored: Track? = null
    private val getTracks = mockk<GetTracks> { coEvery { await(MANGA_ID) } answers { listOfNotNull(stored) } }
    private val tracker = mockk<DeletableTracker>(relaxed = true)
    private val deleteRemoteTrack = DeleteRemoteTrack(getTracks)

    @Test
    fun `an entry is only deleted once the requests before it are done`() = runBlocking<Unit> {
        val lock = TrackRequestLock.of(MANGA_ID, TRACKER_ID)
        lock.lock()
        val deletion = launch(Dispatchers.Unconfined) { deleteRemoteTrack.await(track(), tracker) }
        try {
            deletion.isActive shouldBe true
            coVerify(exactly = 0) { tracker.delete(any()) }
        } finally {
            lock.unlock()
        }
        deletion.join()

        coVerify(exactly = 1) { tracker.delete(track()) }
    }

    @Test
    fun `an entry registered again meanwhile isn't deleted`() = runBlocking<Unit> {
        stored = track().copy(id = 6L)

        deleteRemoteTrack.await(track(), tracker)

        coVerify(exactly = 0) { tracker.delete(any()) }
    }

    @Test
    fun `an entry is deleted when another one was registered meanwhile`() = runBlocking<Unit> {
        stored = track().copy(id = 6L, remoteId = 11L)

        deleteRemoteTrack.await(track(), tracker)

        coVerify(exactly = 1) { tracker.delete(track()) }
    }

    private fun track() = Track(
        id = 5L,
        mangaId = MANGA_ID,
        trackerId = TRACKER_ID,
        remoteId = 10L,
        libraryId = null,
        title = "Title",
        lastChapterRead = 0.0,
        totalChapters = 0L,
        status = 1L,
        score = 0.0,
        remoteUrl = "",
        startDate = 0L,
        finishDate = 0L,
        private = false,
    )

    private companion object {
        // Not the ones of other tests, as the locks are shared
        const val MANGA_ID = 101L
        const val TRACKER_ID = 2L
    }
}
