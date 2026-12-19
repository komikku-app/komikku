package eu.kanade.tachiyomi.data.backup.restore.restorers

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
}
