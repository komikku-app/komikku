package eu.kanade.domain.manga.interactor

import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.chapter.model.ScanlatorFilterEntry

class SetExcludedScanlators(
    private val handler: DatabaseHandler,
) {

    // KMK -->
    suspend fun await(mangaId: Long, excludedScanlators: Set<ScanlatorFilterEntry>) {
        handler.await(inTransaction = true) {
            val currentExcluded = handler.awaitList {
                excluded_scanlatorsQueries.getExcludedScanlatorsByMangaId(mangaId, ::ScanlatorFilterEntry)
            }.toSet()
            if (currentExcluded == excludedScanlators) {
                return@await
            }
            excluded_scanlatorsQueries.deleteByMangaId(mangaId)
            for (entry in excludedScanlators) {
                excluded_scanlatorsQueries.insert(mangaId, entry.scanlator, entry.sourceId)
            }
        }
    }
    // KMK <--
}
