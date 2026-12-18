package eu.kanade.tachiyomi.data.backup.restore.restorers

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class MangaRestorerTest {

    private fun manga(
        favorite: Boolean,
        dateAdded: Long = 42_000,
        favoriteModifiedAt: Long? = null,
    ) = Manga.create().copy(
        favorite = favorite,
        dateAdded = dateAdded,
        favoriteModifiedAt = favoriteModifiedAt,
    )

    @Test
    fun `a restored favorite without a timestamp falls back to date added in seconds`() {
        favoriteModifiedAtForRestore(manga(favorite = true)) shouldBe 42L
    }

    @Test
    fun `a backup timestamp is kept`() {
        favoriteModifiedAtForRestore(
            manga(favorite = true, favoriteModifiedAt = 100),
        ) shouldBe 100L
    }

    @Test
    fun `a backup timestamp of a removed entry is kept`() {
        favoriteModifiedAtForRestore(
            manga(favorite = false, favoriteModifiedAt = 100),
        ) shouldBe 100L
    }

    @Test
    fun `a non favorite without a timestamp gets none`() {
        favoriteModifiedAtForRestore(manga(favorite = false)) shouldBe null
    }
}
