package tachiyomi.domain.chapter.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class ChapterTest {

    private fun chapter(chapterNumber: Double) = Chapter.create().copy(chapterNumber = chapterNumber)

    @Test
    fun `whole numbers are regular`() {
        chapter(0.0).isRegularNumber shouldBe true
        chapter(5.0).isRegularNumber shouldBe true
    }

    @Test
    fun `fractional and unrecognized numbers are not regular`() {
        chapter(5.5).isRegularNumber shouldBe false
        chapter(5.99).isRegularNumber shouldBe false
        chapter(5.98).isRegularNumber shouldBe false
        chapter(5.97).isRegularNumber shouldBe false
        chapter(5.96).isRegularNumber shouldBe false
        chapter(-1.0).isRegularNumber shouldBe false
    }
}
