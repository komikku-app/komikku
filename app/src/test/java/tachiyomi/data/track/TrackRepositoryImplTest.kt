package tachiyomi.data.track

import app.cash.sqldelight.db.QueryResult
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.data.Database
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.Manga_syncQueries
import tachiyomi.domain.track.model.Track

class TrackRepositoryImplTest {

    // mockk unboxes a QueryResult.Value, which the queries can't return
    private val queryResult = mockk<QueryResult<Long>>()
    private val queries = mockk<Manga_syncQueries> {
        every {
            insert(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns queryResult
        every {
            update(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns queryResult
    }
    private val database = mockk<Database> { every { manga_syncQueries } returns queries }
    private val repository = TrackRepositoryImpl(
        object : DatabaseHandler by mockk() {
            override suspend fun <T> await(inTransaction: Boolean, block: suspend Database.() -> T): T {
                // Without one, another write could get in between the check and the write
                inTransaction shouldBe true
                return database.block()
            }
        },
    )

    @Test
    fun `an entry is inserted when its tracker has none`() = runBlocking<Unit> {
        stored(track(trackerId = OTHER_TRACKER_ID))

        repository.insertIfNotTracked(track(remoteId = NEW_ID)) shouldBe true

        verifyInserted(times = 1)
    }

    @Test
    fun `an entry is not inserted when its tracker already has one`() = runBlocking<Unit> {
        stored(track(trackerId = OTHER_TRACKER_ID), track(status = READING))

        repository.insertIfNotTracked(track(remoteId = NEW_ID)) shouldBe false
        repository.insertIfNotTracked(track(remoteId = NEW_ID), replaceableStatus = PLACEHOLDER) shouldBe false

        verifyInserted(times = 0)
    }

    @Test
    fun `an entry with the replaceable status is replaced`() = runBlocking<Unit> {
        stored(track(status = PLACEHOLDER))

        repository.insertIfNotTracked(track(remoteId = NEW_ID), replaceableStatus = PLACEHOLDER) shouldBe true

        verifyInserted(times = 1)
    }

    @Test
    fun `an entry is not inserted when the existing ones can't be read`() = runBlocking<Unit> {
        every { queries.getTracksByMangaId<Track>(any(), any()) } throws IllegalStateException("read failed")

        shouldThrow<IllegalStateException> { repository.insertIfNotTracked(track(remoteId = NEW_ID)) }

        verifyInserted(times = 0)
    }

    @Test
    fun `an entry that is still tracked is updated in its own row`() = runBlocking<Unit> {
        stored(track(trackerId = OTHER_TRACKER_ID, id = 7L), track(id = ROW_ID))

        // One that was just registered doesn't know its row yet
        repository.updateIfStillTracked(track(id = -1L, status = READING)) shouldBe true

        verifyUpdated(times = 1, rowId = ROW_ID)
        verifyInserted(times = 0)
    }

    @Test
    fun `an entry that was removed is not brought back`() = runBlocking<Unit> {
        stored(track(trackerId = OTHER_TRACKER_ID))

        repository.updateIfStillTracked(track()) shouldBe false

        verifyUpdated(times = 0)
        verifyInserted(times = 0)
    }

    @Test
    fun `an entry doesn't overwrite the one that replaced it`() = runBlocking<Unit> {
        stored(track(remoteId = NEW_ID))

        repository.updateIfStillTracked(track()) shouldBe false

        verifyUpdated(times = 0)
        verifyInserted(times = 0)
    }

    @Test
    fun `an entry doesn't overwrite the same one tracked again meanwhile`() = runBlocking<Unit> {
        stored(track(id = ROW_ID + 1))

        repository.updateIfStillTracked(track(id = ROW_ID)) shouldBe false

        verifyUpdated(times = 0)
    }

    @Test
    fun `an entry without a remote ID is told apart by its URL`() = runBlocking<Unit> {
        // The row is the same one, as the ID of a removed row can be used again
        stored(track(remoteId = 0L, remoteUrl = "/title/new"))

        repository.updateIfStillTracked(track(remoteId = 0L, remoteUrl = "/title/old")) shouldBe false
        verifyUpdated(times = 0)

        repository.updateIfStillTracked(track(remoteId = 0L, remoteUrl = "/title/new")) shouldBe true
        verifyUpdated(times = 1, rowId = ROW_ID)
    }

    @Test
    fun `an entry with a remote ID may get another URL`() = runBlocking<Unit> {
        stored(track(remoteUrl = "http://tracker/1"))

        repository.updateIfStillTracked(track(remoteUrl = "https://tracker/1")) shouldBe true

        verifyUpdated(times = 1, rowId = ROW_ID)
    }

    private fun stored(vararg tracks: Track) {
        every { queries.getTracksByMangaId<Track>(MANGA_ID, any()) } returns
            mockk { every { executeAsList() } returns tracks.toList() }
    }

    private fun verifyInserted(times: Int) = verify(exactly = times) {
        queries.insert(
            MANGA_ID, TRACKER_ID, NEW_ID, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
        )
    }

    private fun verifyUpdated(times: Int, rowId: Long? = null) = verify(exactly = times) {
        queries.update(
            any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
            if (rowId != null) rowId else any(),
        )
    }

    private fun track(
        id: Long = ROW_ID,
        trackerId: Long = TRACKER_ID,
        remoteId: Long = EXISTING_ID,
        status: Long = PLACEHOLDER,
        remoteUrl: String = "",
    ) = Track(
        id = id,
        mangaId = MANGA_ID,
        trackerId = trackerId,
        remoteId = remoteId,
        libraryId = null,
        title = "Title",
        lastChapterRead = 0.0,
        totalChapters = 0L,
        status = status,
        score = 0.0,
        remoteUrl = remoteUrl,
        startDate = 0L,
        finishDate = 0L,
        private = false,
    )

    private companion object {
        const val MANGA_ID = 1L
        const val TRACKER_ID = 2L
        const val OTHER_TRACKER_ID = 3L
        const val ROW_ID = 5L
        const val EXISTING_ID = 10L
        const val NEW_ID = 20L
        const val PLACEHOLDER = 0L
        const val READING = 1L
    }
}
