package exh.source

import eu.kanade.tachiyomi.source.AndroidSourceManager
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import org.junit.jupiter.api.Test

// KMK -->
class DelegatedSourcesTest {

    @Test
    fun `No source ID is delegated twice`() {
        val ids = AndroidSourceManager.DELEGATED_SOURCES.flatMap { it.originalSourceIds }
        ids shouldHaveSize ids.toSet().size
    }

    @Test
    fun `Every MangaDex source is delegated, including the multi-language one`() {
        AndroidSourceManager.DELEGATED_SOURCES.single { it.sourceName == "MangaDex" }
            .originalSourceIds shouldContainAll MANGADEX_IDS + 6404943692147160087
    }
}
// KMK <--
