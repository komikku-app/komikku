package exh.source

import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class SourceIdsTest {

    @Test
    fun `Komga IDs include the instances shipped by Keiyoushi`() {
        KOMGA_IDS shouldContainAll listOf(4508733312114627536, 8074481155021144106, 5132811728275817394)
        KOMGA_IDS shouldHaveSize 11
    }

    @Test
    fun `LANraragi IDs include the instances shipped by Keiyoushi`() {
        LANRARAGI_IDS shouldContainAll listOf(4482480338677079857, 6188058704030343819)
        LANRARAGI_IDS shouldHaveSize 10
    }

    @Test
    fun `Kavita and Suwayomi IDs match their API source IDs`() {
        KAVITA_IDS shouldBe setOf(7266875667263635239, 3764816291200082561, 778637366235559582)
        SUWAYOMI_IDS shouldBe setOf(3100117499901280806)
    }
}
// KMK <--
