package tachiyomi.domain.chapter.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
// KMK -->
class ChapterTest {

    private fun chapter(chapterNumber: Double, name: String = "") = Chapter.create().copy(
        chapterNumber = chapterNumber,
        name = name,
    )

    @Test
    fun `whole numbers are not extras`() {
        chapter(0.0).isExtraOrBonus shouldBe false
        chapter(5.0).isExtraOrBonus shouldBe false
    }

    @Test
    fun `fractional markers and named extras are excluded`() {
        chapter(5.96).isExtraOrBonus shouldBe true
        chapter(5.99).isExtraOrBonus shouldBe true
        chapter(5.5, "Chapter 5.5 Bonus").isExtraOrBonus shouldBe true
        chapter(5.5, "Chapter 5.5 Extra").isExtraOrBonus shouldBe true
        chapter(5.0, "Chapter 5 Bonus").isExtraOrBonus shouldBe true
        chapter(5.5, "Side Story").isExtraOrBonus shouldBe true
    }

    @Test
    fun `legitimate fractional and unrecognized chapters are kept`() {
        chapter(5.5).isExtraOrBonus shouldBe false
        chapter(4.1, "Chapter 4.1").isExtraOrBonus shouldBe false
        chapter(-1.0).isExtraOrBonus shouldBe false
    }
}
// KMK <--
