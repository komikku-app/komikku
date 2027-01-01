package eu.kanade.domain.track.interactor

import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track
import kotlin.time.Duration.Companion.milliseconds
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

class AddTracksTest {

    /** Remote IDs of the tracker's entries registered for the manga, oldest first: a new one replaces the last. */
    private val registered = mutableListOf<Long>()

    private val getTracks = mockk<GetTracks> {
        coEvery { await(MANGA_ID) } answers {
            // Another tracker's entry must never count as this one's
            listOfNotNull(track(OTHER_TRACKER_ID, 1L), registered.lastOrNull()?.let { track(TRACKER_ID, it) })
                .map { it.toDomainTrack(idRequired = false)!! }
        }
    }
    private val insertTrack = mockk<InsertTrack> {
        coEvery { await(any()) } answers { registered += firstArg<Track>().remoteId }
        coEvery { awaitIfNotTracked(any(), any()) } answers {
            registered.isEmpty().also { if (it) registered += firstArg<Track>().remoteId }
        }
    }
    private val tracker = mockk<Tracker> {
        coEvery { id } returns TRACKER_ID
        coEvery { bind(any(), any()) } answers { firstArg() }
    }
    private val syncChapterProgress = mockk<SyncChapterProgressWithTrack> {
        coEvery { await(any(), any(), any()) } answers {
            TrackRequestLock.of(MANGA_ID, TRACKER_ID).isLocked shouldBe true
            null
        }
    }
    private val trackerManager = mockk<TrackerManager>()
    private var chapters = emptyList<Chapter>()
    private val addTracks = AddTracks(
        insertTrack = insertTrack,
        syncChapterProgressWithTrack = syncChapterProgress,
        getChaptersByMangaId = mockk<GetChaptersByMangaId> { coEvery { await(any(), any()) } answers { chapters } },
        trackerManager = trackerManager,
        getTracks = getTracks,
    )

    @Test
    fun `without replacing, an entry is registered when the tracker has none`() = runBlocking<Unit> {
        addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID, replaceExisting = false)

        registered.shouldContainExactly(NEW_ID)
    }

    @Test
    fun `without replacing, an entry registered before is kept and nothing is sent to the tracker`() =
        runBlocking<Unit> {
            registered += EXISTING_ID

            addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID, replaceExisting = false)

            registered.shouldContainExactly(EXISTING_ID)
            coVerify(exactly = 0) { tracker.bind(any(), any()) }
        }

    @Test
    fun `without replacing, an entry registered while binding is kept`() = runBlocking<Unit> {
        coEvery { tracker.bind(any(), any()) } answers {
            registered += EXISTING_ID
            firstArg()
        }

        addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID, replaceExisting = false)

        registered.shouldContainExactly(EXISTING_ID)
    }

    @Test
    fun `an entry the user picks replaces the existing one`() = runBlocking<Unit> {
        registered += EXISTING_ID

        addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID)

        registered.shouldContainExactly(EXISTING_ID, NEW_ID)
    }

    @Test
    fun `the progress is synced with the entry as it is stored, unless it was replaced`() = runBlocking<Unit> {
        addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID)
        coVerify(exactly = 1) { syncChapterProgress.await(MANGA_ID, match { it.remoteId == NEW_ID }, tracker) }

        coEvery { insertTrack.await(any()) } answers { registered += EXISTING_ID }
        addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID)
        coVerify(exactly = 1) { syncChapterProgress.await(any(), any(), any()) }
    }

    @Test
    fun `an entry is only sent once the requests before it are done`() = waitsForRequestsBefore(tracker) {
        addTracks.bind(tracker, track(TRACKER_ID, NEW_ID), MANGA_ID)
    }

    @Test
    fun `a matched entry is only sent once the requests before it are done`() {
        val enhancedTracker = mockk<BaseTracker>(moreInterfaces = arrayOf(EnhancedTracker::class)) {
            coEvery { id } returns TRACKER_ID
        }
        every { (enhancedTracker as EnhancedTracker).accept(any<Source>()) } returns true
        coEvery { (enhancedTracker as EnhancedTracker).match(any()) } returns TrackSearch.create(TRACKER_ID).apply {
            remote_id = NEW_ID
            title = "Title"
            tracking_url = ""
        }
        every { trackerManager.loggedInTrackers() } returns listOf(enhancedTracker)

        waitsForRequestsBefore(enhancedTracker) {
            addTracks.bindEnhancedTrackers(Manga.create().copy(id = MANGA_ID), mockk())
        }
    }

    @Test
    fun `an entry is added again after the deletion that waited before it`() = runBlocking<Unit> {
        val requests = mutableListOf<String>()
        val deletableTracker = mockk<DeletableTracker> { coEvery { delete(any()) } answers { requests += "delete" } }
        coEvery { tracker.bind(any(), any()) } answers {
            requests += "add"
            firstArg()
        }
        val entry = track(TRACKER_ID, NEW_ID)
        val lock = TrackRequestLock.of(MANGA_ID, TRACKER_ID)

        lock.lock()
        val deletion = launch(Dispatchers.Unconfined) {
            DeleteRemoteTrack(getTracks).await(entry.toDomainTrack()!!, deletableTracker)
        }
        val adding = launch(Dispatchers.IO) { addTracks.bind(tracker, entry, MANGA_ID) }
        delay(200.milliseconds)
        lock.unlock()
        deletion.join()
        adding.join()

        requests.shouldContainExactly("delete", "add")
        registered.shouldContainExactly(NEW_ID)
    }

    @Test
    fun `chapters read while an entry waits to be added count, but never lower its progress`() = runBlocking<Unit> {
        coEvery { tracker.setRemoteLastChapterRead(any(), any(), any()) } answers { firstArg() }
        val lock = TrackRequestLock.of(MANGA_ID, TRACKER_ID)

        lock.lock()
        // It was started before, so its history isn't needed
        val entry = track(TRACKER_ID, NEW_ID).apply { started_reading_date = 1L }
        val adding = launch(Dispatchers.IO) { addTracks.bind(tracker, entry, MANGA_ID) }
        delay(200.milliseconds)
        chapters = listOf(Chapter.create().copy(chapterNumber = 12.0, read = true))
        lock.unlock()
        adding.join()

        coVerify(exactly = 1) { tracker.bind(any(), hasReadChapters = true) }
        coVerify(exactly = 1) { tracker.setRemoteLastChapterRead(any(), 12, onlyRaise = true) }
    }

    /** Checks that [add] neither sends nor stores the entry before its turn, and keeps its turn for both. */
    private fun waitsForRequestsBefore(tracker: Tracker, add: suspend () -> Unit) = runBlocking<Unit> {
        val lock = TrackRequestLock.of(MANGA_ID, TRACKER_ID)
        val turns = mutableListOf<Boolean>()
        coEvery { tracker.bind(any(), any()) } answers {
            turns += lock.isLocked
            firstArg()
        }
        coEvery { insertTrack.await(any()) } answers { turns += lock.isLocked }

        lock.lock()
        val adding = launch(Dispatchers.IO) { add() }
        try {
            // Long enough for it to get to the lock, on its own thread
            delay(200.milliseconds)
            turns.shouldBeEmpty()
        } finally {
            lock.unlock()
        }
        adding.join()

        turns.shouldContainExactly(true, true)
    }

    private fun track(trackerId: Long, remoteId: Long): DbTrack = DbTrack.create(trackerId).apply {
        id = remoteId
        manga_id = MANGA_ID
        remote_id = remoteId
        title = "Title"
    }

    private companion object {
        const val MANGA_ID = 1L
        const val TRACKER_ID = 2L
        const val OTHER_TRACKER_ID = 3L
        const val EXISTING_ID = 10L
        const val NEW_ID = 20L
    }
}
