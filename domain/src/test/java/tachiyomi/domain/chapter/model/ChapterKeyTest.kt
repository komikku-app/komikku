// KMK -->
package tachiyomi.domain.chapter.model

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class ChapterKeyTest {

    private fun chapter(
        chapterNumber: Double,
        name: String,
        scanlator: String? = null,
    ) = Chapter.create().copy(
        chapterNumber = chapterNumber,
        name = name,
        scanlator = scanlator,
    )

    @Test
    fun `same chapter number shares key across scanlators`() {
        val a = chapter(20.0, "Chapter 20", scanlator = "Scanlator A")
        val b = chapter(20.0, "Ch. 20", scanlator = "Scanlator B")

        a.uniqueKey() shouldBe b.uniqueKey()
    }

    @Test
    fun `different chapter numbers have different keys`() {
        chapter(20.0, "Chapter 20").uniqueKey() shouldBe "n20.0"
        chapter(21.0, "Chapter 21").uniqueKey() shouldBe "n21.0"
    }

    @Test
    fun `unrecognized numbers use the exact name`() {
        val a = chapter(-1.0, "Extra")
        val b = chapter(-1.0, "Extra")
        val c = chapter(-1.0, "extra")

        a.uniqueKey() shouldBe "sExtra"
        c.uniqueKey() shouldBe "sextra"
        a.uniqueKey() shouldBe b.uniqueKey()
        a.uniqueKey() shouldNotBe c.uniqueKey()
    }
}
// KMK <--
