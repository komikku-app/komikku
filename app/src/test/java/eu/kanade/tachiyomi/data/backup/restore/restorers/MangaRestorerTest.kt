package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.CustomMangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory

class MangaRestorerTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun before() {
            // Manga reads custom info through Injekt
            Injekt.addSingletonFactory {
                GetCustomMangaInfo(
                    object : CustomMangaRepository {
                        override fun get(mangaId: Long) = null
                        override fun set(mangaInfo: CustomMangaInfo) = Unit
                    },
                )
            }
        }
    }

    private fun manga(favorite: Boolean, dateAdded: Long) = Manga.create().copy(
        favorite = favorite,
        dateAdded = dateAdded,
    )

    @Test
    fun `an entry the restore adds to the library takes its date added from the side that has it there`() {
        restoredDateAdded(
            base = manga(favorite = false, dateAdded = 0),
            newer = manga(favorite = true, dateAdded = 42_000),
        ) shouldBe 42_000
    }

    @Test
    fun `an entry already in the library keeps its date added when the other side doesn't have it there`() {
        restoredDateAdded(
            base = manga(favorite = true, dateAdded = 42_000),
            newer = manga(favorite = false, dateAdded = 0),
        ) shouldBe 42_000
    }

    @Test
    fun `an entry in the library on both sides keeps the base date added`() {
        restoredDateAdded(
            base = manga(favorite = true, dateAdded = 42_000),
            newer = manga(favorite = true, dateAdded = 7_000),
        ) shouldBe 42_000
    }

    @Test
    fun `an entry in the library on neither side keeps the base date added`() {
        restoredDateAdded(
            base = manga(favorite = false, dateAdded = 0),
            newer = manga(favorite = false, dateAdded = 0),
        ) shouldBe 0
    }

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
