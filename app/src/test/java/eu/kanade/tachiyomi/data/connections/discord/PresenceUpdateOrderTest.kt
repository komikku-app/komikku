// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PresenceUpdateOrderTest {

    private val order = PresenceUpdateOrder()

    @Test
    fun `updates that finish in order are all applied`() {
        val first = order.next()
        val second = order.next()

        order.tryApply(first) shouldBe true
        order.tryApply(second) shouldBe true
        order.tryApply(order.next()) shouldBe true
    }

    @Test
    fun `a reader update that finishes after the reader was left is skipped`() {
        val reader = order.next()
        val leaving = order.next()

        order.tryApply(leaving) shouldBe true
        order.tryApply(reader) shouldBe false

        // Returning to the reader works again
        order.tryApply(order.next()) shouldBe true
    }

    @Test
    fun `an update that is never applied doesn't hold back an older one`() {
        val reader = order.next()
        order.next()

        order.tryApply(reader) shouldBe true
    }
}
// KMK <--
