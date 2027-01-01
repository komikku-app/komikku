package eu.kanade.tachiyomi.ui.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class LibraryTagPriorityTest {

    private val tagPriority = listOf("Seinen", "Action", "Romance")

    @Test
    fun `entries with combinations follow their highest-priority tag`() {
        val entries = listOf(
            listOf("Action"),
            listOf("Seinen", "Action"),
            listOf("Seinen"),
        )

        val sorted = entries.sortedWith { first, second ->
            compareMangaByTagPriority(first, second, tagPriority)
        }

        sorted shouldBe listOf(
            listOf("Seinen"),
            listOf("Seinen", "Action"),
            listOf("Action"),
        )
    }

    @Test
    fun `additional tags break ties by priority`() {
        val seinenRomance = listOf("Seinen", "Romance")
        val seinenAction = listOf("Seinen", "Action")

        compareMangaByTagPriority(seinenAction, seinenRomance, tagPriority) shouldBe -1
        compareMangaByTagPriority(seinenRomance, seinenAction, tagPriority) shouldBe 1
    }

    @Test
    fun `entries without matching tags keep their existing ordering`() {
        val noGenres: List<String>? = null
        val unmatched = listOf("Unmatched")
        val matched = listOf("Seinen")

        compareMangaByTagPriority(noGenres, matched, tagPriority) shouldBe -1
        compareMangaByTagPriority(unmatched, matched, tagPriority) shouldBe -1
        compareMangaByTagPriority(noGenres, unmatched, tagPriority) shouldBe 0
    }

    @Test
    fun `entries with the same matching rank list tie for alphabetical sorting`() {
        val first = listOf("Action", "Extra")
        val second = listOf("Action")

        compareMangaByTagPriority(first, second, tagPriority) shouldBe 0
    }
}
// KMK <--
