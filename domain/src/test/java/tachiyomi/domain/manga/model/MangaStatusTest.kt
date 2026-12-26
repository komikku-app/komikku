package tachiyomi.domain.manga.model

import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class MangaStatusTest {

    @Test
    fun `treats completed and cancelled statuses as finished`() {
        SManga.COMPLETED.toLong().isCompletedOrCancelled() shouldBe true
        SManga.CANCELLED.toLong().isCompletedOrCancelled() shouldBe true
    }

    @Test
    fun `does not treat other statuses as finished`() {
        listOf(
            SManga.UNKNOWN,
            SManga.ONGOING,
            SManga.LICENSED,
            SManga.PUBLISHING_FINISHED,
            SManga.ON_HIATUS,
        ).forEach {
            it.toLong().isCompletedOrCancelled() shouldBe false
        }
    }
}
// KMK <--
