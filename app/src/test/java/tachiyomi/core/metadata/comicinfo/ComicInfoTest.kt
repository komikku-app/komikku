package tachiyomi.core.metadata.comicinfo

import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class ComicInfoTest {

    @Test
    fun `copyFromComicInfo clears fields missing from the file`() {
        val manga = SManga.create().apply {
            url = "/manga/test"
            title = "Old title"
            author = "Old author"
            artist = "Old artist"
            description = "Old description"
            genre = "Old genre"
        }

        manga.copyFromComicInfo(
            ComicInfo(
                title = null,
                series = ComicInfo.Series("New title"),
                number = null,
                summary = null,
                writer = null,
                penciller = null,
                inker = null,
                colorist = null,
                letterer = null,
                coverArtist = null,
                translator = null,
                genre = null,
                tags = null,
                web = null,
                publishingStatus = null,
                categories = null,
                source = null,
                padding = null,
            ),
        )

        manga.title shouldBe "New title"
        manga.author shouldBe null
        manga.artist shouldBe null
        manga.description shouldBe null
        manga.genre shouldBe null
        manga.status shouldBe SManga.UNKNOWN
    }
}
// KMK <--
