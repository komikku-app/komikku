package eu.kanade.tachiyomi.data.track.comick.dto

import eu.kanade.tachiyomi.data.track.comick.toHid
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ComickSearchResultTest {

    // KMK -->
    @Test
    fun `tracking URL uses the validated ComicK HID instead of catalogue URL`() {
        val remoteId = 42L
        val searchItem = ComickSearchItem(
            hid = remoteId.toHid(),
            title = "Example",
            url = "intent://malicious.example",
        )

        searchItem.toTrackSearch(12L).tracking_url shouldBe "https://comick.dev/comic/${remoteId.toHid()}"
    }
    // KMK <--
}
