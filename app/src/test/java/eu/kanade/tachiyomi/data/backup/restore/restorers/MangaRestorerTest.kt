package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class MangaRestorerTest {

    // KMK -->
    @Test
    fun `Comick backup aliases prefer tracker 12 fields and keep maximum progress`() {
        val houriTrack = BackupTracking(
            syncId = 63,
            libraryId = 100L,
            title = "Houri title",
            lastChapterRead = 8F,
            status = 5,
            score = 2F,
        )
        val komikkuTrack = BackupTracking(
            syncId = 12,
            libraryId = 200L,
            title = "Komikku title",
            lastChapterRead = 3F,
            status = 4,
            score = 7F,
        )

        val merged = mergeBackupTrackingAliases(listOf(houriTrack, komikkuTrack)).single()

        merged.trackerId shouldBe 12L
        merged.libraryId shouldBe 200L
        merged.title shouldBe "Komikku title"
        merged.lastChapterRead shouldBe 8.0
        merged.status shouldBe 4L
        merged.score shouldBe 7.0
    }
    // KMK <--
}
