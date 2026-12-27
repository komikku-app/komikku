// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class RememberedReaderTest {

    private val order = PresenceUpdateOrder()
    private val remembered = RememberedReader(order)

    private val chapter1 = ReaderData(mangaId = 1, chapterNumber = "1", thumbnailUrl = "https://example.com/1.jpg")
    private val chapter2 = ReaderData(mangaId = 1, chapterNumber = "2", thumbnailUrl = "https://example.com/1.jpg")

    @Test
    fun `a restart shows the last screen when the reader was never opened`() {
        val (reader, update) = remembered.forRestart()

        reader shouldBe null
        order.tryApply(update) shouldBe true
    }

    @Test
    fun `a restart shows the latest chapter`() {
        remembered.next(chapter1)
        remembered.next(chapter2)

        remembered.forRestart().first shouldBe chapter2
    }

    @Test
    fun `a restart shows the chapter even after a newer screen was shown`() {
        val reading = remembered.next(chapter1)
        order.tryApply(reading) shouldBe true
        // A tab next to the reader in split screen
        order.tryApply(order.next()) shouldBe true

        val (reader, restart) = remembered.forRestart()

        reader shouldBe chapter1
        order.tryApply(restart) shouldBe true
    }

    @Test
    fun `a restart after leaving the reader shows the last screen with a new number`() {
        remembered.next(chapter1)
        val leaving = remembered.next(null)
        order.tryApply(leaving) shouldBe true

        val (reader, update) = remembered.forRestart()

        reader shouldBe null
        order.tryApply(update) shouldBe true
    }

    @Test
    fun `the reader's numbers follow the other updates`() {
        val screen = order.next()
        val reading = remembered.next(chapter1)

        order.tryApply(reading) shouldBe true
        order.tryApply(screen) shouldBe false
    }

    @Test
    fun `a chapter shown again after a restart doesn't replace leaving the reader`() {
        remembered.next(chapter1)
        // The service restarts and reads the chapter, then the reader is left before it's shown again
        val (_, restart) = remembered.forRestart()
        val leaving = remembered.next(null)

        order.tryApply(leaving) shouldBe true
        order.tryApply(restart) shouldBe false
    }

    @Test
    fun `a chapter shown again after a restart works when it was already shown before`() {
        val reading = remembered.next(chapter1)
        order.tryApply(reading) shouldBe true

        order.tryApply(remembered.forRestart().second) shouldBe true
    }

    @Test
    fun `the reader's update wins over a restart that saw nothing yet`() {
        // The service starts before the reader's update is numbered: the screen it shows is older
        val (reader, restart) = remembered.forRestart()
        val reading = remembered.next(chapter1)

        reader shouldBe null
        order.tryApply(restart) shouldBe true
        order.tryApply(reading) shouldBe true
        // And if the restart's screen is ready only after the chapter was shown, it's skipped
        order.tryApply(restart) shouldBe false
    }
}
// KMK <--
