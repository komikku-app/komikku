package eu.kanade.tachiyomi.data.track

import android.app.Application
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.domain.track.store.trackingQueue
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.util.system.toast
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.io.IOException
import tachiyomi.domain.track.model.Track as DomainTrack

@OptIn(ExperimentalCoroutinesApi::class)
class BaseTrackerTest {

    private val insertTrack = mockk<InsertTrack> { coEvery { awaitIfStillTracked(any()) } returns true }
    private var stored: DomainTrack? = track().toDomainTrack()
    private val getTracks = mockk<GetTracks> { coEvery { await(MANGA_ID) } answers { listOfNotNull(stored) } }
    private val delayedTrackingStore = trackingQueue(ROW_ID to 10f)
    private val tracker = FakeTracker()

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply {
            addSingleton(insertTrack)
            addSingleton(getTracks)
            addSingleton(delayedTrackingStore)
            addSingleton(mockk<Application>())
        }
        // A failed edit shows a toast
        Dispatchers.setMain(Dispatchers.Unconfined)
        mockkStatic("eu.kanade.tachiyomi.util.system.ToastExtensionsKt")
        every { any<Application>().toast(any<String>(), any(), any()) } returns mockk()
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic("eu.kanade.tachiyomi.util.system.ToastExtensionsKt")
        Dispatchers.resetMain()
        Injekt = previousInjekt
    }

    @Test
    fun `an edit only updates an entry that is still tracked`() = runBlocking<Unit> {
        tracker.setRemoteLastChapterRead(track(), 3)

        coVerify(exactly = 1) { insertTrack.awaitIfStillTracked(match { it.id == ROW_ID && it.lastChapterRead == 3.0 }) }
        coVerify(exactly = 0) { insertTrack.await(any()) }
    }

    @Test
    fun `a chapter waiting to be sent doesn't undo a later progress or status edit`() = runBlocking<Unit> {
        tracker.setRemoteLastChapterRead(track(), 3)
        delayedTrackingStore.get(ROW_ID) shouldBe null

        delayedTrackingStore.add(ROW_ID, 10.0)
        tracker.setRemoteStatus(track(), ON_HOLD)
        delayedTrackingStore.get(ROW_ID) shouldBe null
    }

    @Test
    fun `an edit leaves the chapter of an entry that replaced its own`() = runBlocking<Unit> {
        coEvery { insertTrack.awaitIfStillTracked(any()) } returns false

        tracker.setRemoteLastChapterRead(track(), 3)

        delayedTrackingStore.get(ROW_ID) shouldBe 10f
    }

    @Test
    fun `an edit that had to wait builds on what the request before it stored`() = runBlocking<Unit> {
        afterAnotherRequest(
            change = { stored = track().apply { last_chapter_read = 12.0 }.toDomainTrack() },
            edit = { tracker.setRemoteScore(track(), "1") },
        )

        coVerify(exactly = 1) { insertTrack.awaitIfStillTracked(match { it.lastChapterRead == 12.0 && it.score == 1.0 }) }
    }

    @Test
    fun `a chapter whose request fails before an edit's turn doesn't undo it`() = runBlocking<Unit> {
        delayedTrackingStore.remove(ROW_ID)

        afterAnotherRequest(
            change = { delayedTrackingStore.add(ROW_ID, 10.0) },
            edit = { tracker.setRemoteLastChapterRead(track(), 3) },
        )

        delayedTrackingStore.get(ROW_ID) shouldBe null
    }

    @Test
    fun `an edit follows the entry to the row it was stored in again`() = runBlocking<Unit> {
        stored = track().apply { id = ROW_ID + 1 }.toDomainTrack()

        tracker.setRemoteScore(track(), "1")

        coVerify(exactly = 1) { insertTrack.awaitIfStillTracked(match { it.id == ROW_ID + 1 && it.score == 1.0 }) }
    }

    @Test
    fun `an edit doesn't take over another entry's data`() = runBlocking<Unit> {
        stored = track().apply {
            id = ROW_ID + 1
            remote_id = 11L
            last_chapter_read = 12.0
        }.toDomainTrack()

        tracker.setRemoteScore(track(), "1")

        coVerify(exactly = 1) { insertTrack.awaitIfStillTracked(match { it.id == ROW_ID && it.lastChapterRead == 10.0 }) }
    }

    @Test
    fun `an edit made before its entry was removed is still sent`() = runBlocking<Unit> {
        var sent = false

        afterAnotherRequest(
            change = {
                stored = null
                tracker.meanwhile = { sent = true }
            },
            edit = { tracker.setRemoteScore(track(), "1") },
        )

        sent shouldBe true
    }

    @Test
    fun `a progress the user didn't choose only raises the stored one`() = runBlocking<Unit> {
        tracker.setRemoteLastChapterRead(track().apply { last_chapter_read = 0.0 }, 3, onlyRaise = true)
            .last_chapter_read shouldBe 10.0
        coVerify(exactly = 0) { insertTrack.awaitIfStillTracked(any()) }

        delayedTrackingStore.add(ROW_ID, 20.0)
        tracker.setRemoteLastChapterRead(track(), 12, onlyRaise = true).last_chapter_read shouldBe 12.0

        coVerify(exactly = 1) { insertTrack.awaitIfStillTracked(match { it.lastChapterRead == 12.0 }) }
        // Later than the one that was set, so it still has to be sent
        delayedTrackingStore.get(ROW_ID) shouldBe 20f
    }

    /** Starts [edit] while another request for the entry is running, which then makes [change]. */
    private suspend fun afterAnotherRequest(change: () -> Unit, edit: suspend () -> Unit) = coroutineScope {
        val lock = TrackRequestLock.of(MANGA_ID, TRACKER_ID)
        lock.lock()
        tracker.meanwhile = { lock.isLocked shouldBe true }
        val waiting = launch(Dispatchers.Unconfined) { edit() }
        try {
            waiting.isActive shouldBe true
            coVerify(exactly = 0) { insertTrack.awaitIfStillTracked(any()) }

            change()
        } finally {
            // A failed check must not leave the other tests waiting
            lock.unlock()
        }
        waiting.join()
    }

    @Test
    fun `a chapter waiting to be sent is kept after other edits`() = runBlocking<Unit> {
        tracker.setRemoteStartDate(track(), 1L)
        tracker.setRemoteFinishDate(track(), 1L)
        tracker.setRemotePrivate(track(), true)
        tracker.setRemoteScore(track(), "1")

        delayedTrackingStore.get(ROW_ID) shouldBe 10f
    }

    @Test
    fun `a chapter waiting to be sent is kept when the edit fails`() = runBlocking<Unit> {
        tracker.meanwhile = { throw IOException("offline") }

        tracker.setRemoteLastChapterRead(track(), 3)

        coVerify(exactly = 0) { insertTrack.awaitIfStillTracked(any()) }
        delayedTrackingStore.get(ROW_ID) shouldBe 10f
    }

    private fun track(): Track = Track.create(TRACKER_ID).apply {
        id = ROW_ID
        manga_id = MANGA_ID
        remote_id = 10L
        title = "Title"
        last_chapter_read = 10.0
    }

    private class FakeTracker : BaseTracker(TRACKER_ID, "Fake") {
        /** What happens while the request is running. */
        var meanwhile: () -> Unit = {}

        override suspend fun update(track: Track, didReadChapter: Boolean): Track {
            meanwhile()
            return track
        }

        override fun getLogo(): Int = 0
        override fun getStatusList(): List<Long> = listOf(READING, COMPLETED, ON_HOLD)
        override fun getStatus(status: Long): StringResource? = null
        override fun getReadingStatus(): Long = READING
        override fun getRereadingStatus(): Long = -1L
        override fun getCompletionStatus(): Long = COMPLETED
        override fun getScoreList(): ImmutableList<String> = persistentListOf("0", "1")
        override fun displayScore(track: DomainTrack): String = ""
        override suspend fun bind(track: Track, hasReadChapters: Boolean): Track = track
        override suspend fun search(query: String): List<TrackSearch> = emptyList()
        override suspend fun refresh(track: Track): Track = track
        override suspend fun login(username: String, password: String) = Unit
        override fun hasNotStartedReading(status: Long): Boolean = false
    }

    private companion object {
        const val MANGA_ID = 1L
        const val TRACKER_ID = 2L
        const val ROW_ID = 5L
        const val READING = 1L
        const val COMPLETED = 2L
        const val ON_HOLD = 3L
    }
}
