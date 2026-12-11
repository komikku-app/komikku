package eu.kanade.tachiyomi.data.track

import eu.kanade.tachiyomi.data.track.comick.Comick
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

class TrackStatusTest {

    // KMK -->
    @Test
    fun `ComicK statuses map to library tracking statuses`() {
        val comick = mockk<Comick> {
            every { id } returns 12L
        }
        val trackerManager = mockk<TrackerManager>(relaxed = true) {
            every { mdList.id } returns 60L
            every { myAnimeList.id } returns 1L
            every { aniList.id } returns 2L
            every { kitsu.id } returns 3L
            every { shikimori.id } returns 4L
            every { bangumi.id } returns 5L
            every { this@mockk.comick } returns comick
        }

        TrackStatus.parseTrackerStatus(trackerManager, comick.id, Comick.READING) shouldBe TrackStatus.READING
        TrackStatus.parseTrackerStatus(trackerManager, comick.id, Comick.COMPLETED) shouldBe TrackStatus.COMPLETED
        TrackStatus.parseTrackerStatus(trackerManager, comick.id, Comick.ON_HOLD) shouldBe TrackStatus.PAUSED
        TrackStatus.parseTrackerStatus(trackerManager, comick.id, Comick.PLAN_TO_READ) shouldBe TrackStatus.PLAN_TO_READ
        TrackStatus.parseTrackerStatus(trackerManager, comick.id, Comick.DROPPED) shouldBe TrackStatus.DROPPED
        TrackStatus.parseTrackerStatus(trackerManager, comick.id, 0) shouldBe null
    }
    // KMK <--
}
