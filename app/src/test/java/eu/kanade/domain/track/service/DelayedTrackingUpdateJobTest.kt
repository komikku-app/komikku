package eu.kanade.domain.track.service

import androidx.work.ListenableWorker.Result
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.store.trackingQueue
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

class DelayedTrackingUpdateJobTest {

    private val delayedTrackingStore = trackingQueue(ROW_ID to QUEUED_CHAPTER)
    private val stored = ConcurrentHashMap<Long, Track>()

    /** The row IDs of the tracks sent to their tracker, with the chapter. */
    private val sent = ConcurrentHashMap<Long, Double>()

    /** What happens while a request is running. */
    private var meanwhile: () -> Unit = {}

    // Each track belongs to the tracker with its row ID
    private val fakeTrackers = listOf(ROW_ID, OTHER_ROW_ID).associateWith { trackerId ->
        mockk<BaseTracker> {
            every { isLoggedIn } returns true
            coEvery { refresh(any()) } answers { firstArg() }
            coEvery { update(any(), any()) } answers {
                meanwhile()
                firstArg<DbTrack>().also {
                    it.tracker_id shouldBe trackerId
                    sent[it.id!!] = it.last_chapter_read
                }
            }
        }
    }
    private val getTracks = mockk<GetTracks> {
        coEvery { awaitOne(any()) } answers { stored[firstArg<Long>()] }
        coEvery { await(MANGA_ID) } answers { stored.values.toList() }
    }
    private val insertTrack = mockk<InsertTrack> {
        coEvery { awaitIfStillTracked(any()) } answers {
            val track = firstArg<Track>()
            (stored[track.id]?.isSameEntryAs(track) == true).also { if (it) stored[track.id] = track }
        }
    }
    private val trackChapter = TrackChapter(
        getTracks = getTracks,
        trackerManager = mockk<TrackerManager> { every { get(any<Long>()) } answers { fakeTrackers[firstArg<Long>()] } },
        insertTrack = insertTrack,
        delayedTrackingStore = delayedTrackingStore,
    )

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply {
            addSingleton(getTracks)
            addSingleton(trackChapter)
            addSingleton(delayedTrackingStore)
        }
    }

    @AfterEach
    fun tearDown() {
        Injekt = previousInjekt
    }

    private fun run() = runBlocking {
        DelayedTrackingUpdateJob(mockk(relaxed = true), mockk(relaxed = true)).doWork()
    }

    @Test
    fun `a queued chapter past the entry's progress is sent`() {
        store(ROW_ID, lastChapterRead = 3.0)

        run() shouldBe Result.success()

        sent.toList().shouldContainExactly(ROW_ID to QUEUED_CHAPTER.toDouble())
        delayedTrackingStore.getItems().shouldBeEmpty()
    }

    @Test
    fun `a queued chapter is only sent to its own tracker`() {
        // Chapter 10.1 waited for both trackers, until the progress on the other one was lowered
        store(ROW_ID, lastChapterRead = 9.0)
        store(OTHER_ROW_ID, lastChapterRead = 5.0)

        run() shouldBe Result.success()

        sent.keys.shouldContainExactly(ROW_ID)
        stored[OTHER_ROW_ID]!!.lastChapterRead shouldBe 5.0
    }

    @Test
    fun `a chapter queued for two trackers is sent to both`() {
        delayedTrackingStore.add(OTHER_ROW_ID, 10.1)
        store(ROW_ID, lastChapterRead = 9.0)
        store(OTHER_ROW_ID, lastChapterRead = 9.0)

        run() shouldBe Result.success()

        sent.keys.shouldContainExactlyInAnyOrder(ROW_ID, OTHER_ROW_ID)
        delayedTrackingStore.getItems().shouldBeEmpty()
    }

    @Test
    fun `a queued chapter dropped while another one is sent stays unsent`() {
        delayedTrackingStore.add(OTHER_ROW_ID, 10.1)
        store(ROW_ID, lastChapterRead = 9.0)
        store(OTHER_ROW_ID, lastChapterRead = 9.0)
        // Editing the other entry drops its chapter
        meanwhile = { listOf(ROW_ID, OTHER_ROW_ID).filterNot(sent::containsKey).forEach(delayedTrackingStore::remove) }

        run() shouldBe Result.success()

        sent.size shouldBe 1
    }

    @Test
    fun `a later chapter queued while another one is sent goes out instead`() {
        delayedTrackingStore.add(OTHER_ROW_ID, 10.1)
        store(ROW_ID, lastChapterRead = 9.0)
        store(OTHER_ROW_ID, lastChapterRead = 9.0)
        meanwhile = {
            listOf(ROW_ID, OTHER_ROW_ID).filterNot(sent::containsKey).forEach { delayedTrackingStore.add(it, 11.0) }
        }

        run()

        sent.values.shouldContainExactlyInAnyOrder(QUEUED_CHAPTER.toDouble(), 11.0)
    }

    @Test
    fun `a sent chapter leaves the one of an entry that replaced its own`() = runBlocking<Unit> {
        store(ROW_ID, lastChapterRead = 9.0)
        meanwhile = { stored[ROW_ID] = stored[ROW_ID]!!.copy(mangaId = 2L) }

        trackChapter.await(mockk(), MANGA_ID, chapterNumber = 10.5, setupJobOnFailure = false)

        delayedTrackingStore.get(ROW_ID) shouldBe QUEUED_CHAPTER
    }

    @Test
    fun `a sent chapter leaves a later one in the queue`() = runBlocking<Unit> {
        store(ROW_ID, lastChapterRead = 9.0)
        meanwhile = { delayedTrackingStore.add(ROW_ID, 11.0) }

        trackChapter.await(mockk(), MANGA_ID, chapterNumber = 10.5, setupJobOnFailure = false)

        delayedTrackingStore.get(ROW_ID) shouldBe 11f
    }

    @Test
    fun `a chapter that fails is queued only for an entry that is still tracked`() = runBlocking<Unit> {
        delayedTrackingStore.remove(ROW_ID)
        store(ROW_ID, lastChapterRead = 9.0)
        meanwhile = { throw IOException("offline") }
        trackChapter.await(mockk(), MANGA_ID, chapterNumber = 10.0, setupJobOnFailure = false)
        delayedTrackingStore.get(ROW_ID) shouldBe 10f

        // Removed, or replaced by an entry that got the same row ID
        listOf<(Track) -> Track?>(
            { null },
            { it.copy(mangaId = 2L) },
            { it.copy(trackerId = OTHER_ROW_ID) },
            { it.copy(remoteId = 2L) },
            { it.copy(remoteUrl = "other") },
        ).forEach { change ->
            delayedTrackingStore.remove(ROW_ID)
            store(ROW_ID, lastChapterRead = 9.0)
            meanwhile = {
                stored.computeIfPresent(ROW_ID) { _, track -> change(track) }
                throw IOException("offline")
            }
            trackChapter.await(mockk(), MANGA_ID, chapterNumber = 10.0, setupJobOnFailure = false)
            delayedTrackingStore.get(ROW_ID) shouldBe null
        }
    }

    @Test
    fun `reading a chapter updates all trackers`() = runBlocking<Unit> {
        store(ROW_ID, lastChapterRead = 9.0)
        store(OTHER_ROW_ID, lastChapterRead = 5.0)

        trackChapter.await(mockk(), MANGA_ID, chapterNumber = 10.0, setupJobOnFailure = false)

        sent.keys.shouldContainExactlyInAnyOrder(ROW_ID, OTHER_ROW_ID)
    }

    @Test
    fun `a queued chapter the entry already reached is dropped`() {
        // 10.1 is a little less than the same chapter in the queue, which keeps it as a Float
        listOf(QUEUED_CHAPTER.toString().toDouble(), 12.0).forEach { lastChapterRead ->
            delayedTrackingStore.add(ROW_ID, 10.1)
            store(ROW_ID, lastChapterRead)

            run() shouldBe Result.success()

            delayedTrackingStore.getItems().shouldBeEmpty()
            sent.keys.shouldBeEmpty()
        }
    }

    @Test
    fun `a queued chapter of a removed entry is dropped`() {
        run() shouldBe Result.success()

        delayedTrackingStore.getItems().shouldBeEmpty()
        sent.keys.shouldBeEmpty()
    }

    private fun store(rowId: Long, lastChapterRead: Double) {
        stored[rowId] = DbTrack.create(rowId).apply {
            id = rowId
            manga_id = MANGA_ID
            title = "Title"
            last_chapter_read = lastChapterRead
        }.toDomainTrack()!!
    }

    private companion object {
        const val ROW_ID = 5L
        const val OTHER_ROW_ID = 6L
        const val MANGA_ID = 1L
        const val QUEUED_CHAPTER = 10.1f
    }
}
