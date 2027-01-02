package eu.kanade.domain.track.interactor

import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.tachiyomi.data.track.BaseTracker
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/**
 * A request for a tracked entry must not bring it back when it was removed or replaced meanwhile, nor undo what another
 * request for it changed.
 */
class TrackWriteBackTest {

    private val stored = mutableListOf(track(EXISTING_ID))

    private val repository = mockk<TrackRepository> {
        coEvery { getTracksByMangaId(MANGA_ID) } answers { stored.toList() }
        coEvery { insert(any()) } answers {
            stored.clear()
            stored += firstArg<Track>()
        }
        coEvery { updateIfStillTracked(any()) } answers {
            val track = firstArg<Track>()
            val isTracked = stored.removeAll { it.remoteId == track.remoteId }
            if (isTracked) stored += track
            isTracked
        }
    }
    private val insertTrack = InsertTrack(repository)

    /** What the user does while the request is running. */
    private var meanwhile: () -> Unit = {}

    private val tracker = mockk<BaseTracker> {
        every { id } returns TRACKER_ID
        every { isLoggedIn } returns true
        coEvery { refresh(any()) } answers {
            meanwhile()
            firstArg<DbTrack>().apply { score = NEW_SCORE }
        }
        coEvery { update(any(), any()) } answers {
            meanwhile()
            firstArg()
        }
    }

    private val syncChapterProgress = mockk<SyncChapterProgressWithTrack> {
        coEvery { await(any(), any(), any()) } returns null
        coEvery { sync(any(), any(), any()) } returns null
    }

    private suspend fun refresh(enhancedTrackersOnly: Boolean = true) {
        RefreshTracks(
            getTracks = GetTracks(repository),
            trackerManager = mockk { every { get(TRACKER_ID) } returns tracker },
            insertTrack = insertTrack,
            syncChapterProgressWithTrack = syncChapterProgress,
        ).await(MANGA_ID, enhancedTrackersOnly).shouldBeEmpty()
    }

    private suspend fun readChapter() {
        TrackChapter(
            getTracks = GetTracks(repository),
            trackerManager = mockk { every { get(TRACKER_ID) } returns tracker },
            insertTrack = insertTrack,
            delayedTrackingStore = mockk(relaxed = true),
        ).await(mockk(), MANGA_ID, chapterNumber = 1.0, setupJobOnFailure = false)
    }

    private suspend fun syncProgress() {
        SyncChapterProgressWithTrack(
            updateChapter = mockk(),
            insertTrack = insertTrack,
            getChaptersByMangaId = mockk {
                coEvery { await(any(), any()) } returns
                    listOf(Chapter.create().copy(id = 1L, mangaId = MANGA_ID, chapterNumber = 1.0, read = true))
            },
        ).sync(MANGA_ID, track(EXISTING_ID), tracker)
    }

    @Test
    fun `a refresh updates the entry`() = runBlocking<Unit> {
        refresh()

        stored.map { it.remoteId to it.score }.shouldContainExactly(EXISTING_ID to NEW_SCORE)
    }

    @Test
    fun `a refresh syncs the chapters only with an entry that is still tracked`() = runBlocking<Unit> {
        refresh()
        refresh(enhancedTrackersOnly = false)
        coVerify(exactly = 1) { syncChapterProgress.await(MANGA_ID, any(), tracker) }
        coVerify(exactly = 1) { syncChapterProgress.sync(MANGA_ID, any(), tracker) }

        listOf({ stored.clear() }, { stored[0] = track(NEW_ID) }).forEach {
            listOf(true, false).forEach { enhancedTrackersOnly ->
                stored.clear()
                stored += track(EXISTING_ID)
                meanwhile = it
                refresh(enhancedTrackersOnly)
            }
        }
        coVerify(exactly = 1) { syncChapterProgress.await(any(), any(), any()) }
        coVerify(exactly = 1) { syncChapterProgress.sync(any(), any(), any()) }
    }

    @Test
    fun `reading a chapter and syncing the progress update the entry`() = runBlocking<Unit> {
        readChapter()
        stored.map { it.remoteId to it.lastChapterRead }.shouldContainExactly(EXISTING_ID to 1.0)

        stored[0] = track(EXISTING_ID)
        syncProgress()
        stored.map { it.remoteId to it.lastChapterRead }.shouldContainExactly(EXISTING_ID to 1.0)
    }

    @Test
    fun `a refresh doesn't bring back a removed entry`() = staysRemoved { refresh() }

    @Test
    fun `reading a chapter doesn't bring back a removed entry`() = staysRemoved { readChapter() }

    @Test
    fun `syncing the progress doesn't bring back a removed entry`() = staysRemoved { syncProgress() }

    @Test
    fun `a refresh doesn't replace an entry picked meanwhile`() = staysReplaced { refresh() }

    @Test
    fun `reading a chapter doesn't replace an entry picked meanwhile`() = staysReplaced { readChapter() }

    @Test
    fun `syncing the progress doesn't replace an entry picked meanwhile`() = staysReplaced { syncProgress() }

    @Test
    fun `a refresh that had to wait builds on what the request before it stored`() = runBlocking<Unit> {
        afterAnotherRequest(change = { it.copy(title = "New title") }) { refresh() }

        stored.map { Triple(it.title, it.score, it.lastChapterRead) }
            .shouldContainExactly(Triple("New title", NEW_SCORE, 0.0))
    }

    @Test
    fun `an earlier chapter whose turn comes last doesn't lower the progress`() = runBlocking<Unit> {
        afterAnotherRequest(change = { it.copy(lastChapterRead = 2.0) }) { readChapter() }

        stored.map { it.lastChapterRead }.shouldContainExactly(2.0)
        coVerify(exactly = 0) { tracker.update(any(), any()) }
    }

    @Test
    fun `a chapter read while an edit lowers the progress is sent after it`() = runBlocking<Unit> {
        stored[0] = track(EXISTING_ID).copy(lastChapterRead = 5.0)

        afterAnotherRequest(change = { it.copy(lastChapterRead = 0.0) }) { readChapter() }

        stored.map { it.lastChapterRead }.shouldContainExactly(1.0)
    }

    @Test
    fun `a request that had to wait leaves an entry removed meanwhile alone`() = runBlocking<Unit> {
        listOf<suspend () -> Unit>({ refresh() }, { readChapter() }).forEach { request ->
            stored.clear()
            stored += track(EXISTING_ID)
            afterAnotherRequest(change = { null }, request)
        }

        stored.shouldBeEmpty()
        coVerify(exactly = 0) { tracker.refresh(any()) }
        coVerify(exactly = 0) { tracker.update(any(), any()) }
    }

    /** Starts [request] while another one for the entry is running, which then stores [change]. */
    private suspend fun afterAnotherRequest(change: (Track) -> Track?, request: suspend () -> Unit) = coroutineScope {
        val lock = TrackRequestLock.of(MANGA_ID, TRACKER_ID)
        lock.lock()
        val waiting = launch(Dispatchers.Unconfined) { request() }
        try {
            waiting.isActive shouldBe true
            coVerify(exactly = 0) { tracker.refresh(any()) }

            val changed = change(stored.single())
            stored.clear()
            changed?.let { stored += it }
        } finally {
            // A failed check must not leave the other tests waiting
            lock.unlock()
        }
        waiting.join()
    }

    private fun staysRemoved(request: suspend () -> Unit) = runBlocking<Unit> {
        meanwhile = { stored.clear() }

        request()

        stored.shouldBeEmpty()
    }

    private fun staysReplaced(request: suspend () -> Unit) = runBlocking<Unit> {
        meanwhile = { stored[0] = track(NEW_ID) }

        request()

        stored.shouldContainExactly(track(NEW_ID))
    }

    private fun track(remoteId: Long): Track = DbTrack.create(TRACKER_ID).apply {
        id = remoteId
        manga_id = MANGA_ID
        remote_id = remoteId
        title = "Title"
    }.toDomainTrack()!!

    private companion object {
        const val MANGA_ID = 1L
        const val TRACKER_ID = 2L
        const val EXISTING_ID = 10L
        const val NEW_ID = 20L
        const val NEW_SCORE = 5.0
    }
}
