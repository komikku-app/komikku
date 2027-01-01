package eu.kanade.domain.manga.interactor

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.chapter.model.ScanlatorFilterEntry

class GetExcludedScanlators(
    private val handler: DatabaseHandler,
) {

    // KMK -->
    suspend fun await(mangaId: Long): Set<ScanlatorFilterEntry> {
        return handler.awaitList {
            excluded_scanlatorsQueries.getExcludedScanlatorsByMangaId(mangaId, ::ScanlatorFilterEntry)
        }
            .toSet()
    }

    fun subscribe(mangaId: Long): Flow<Set<ScanlatorFilterEntry>> {
        return handler.subscribeToList {
            excluded_scanlatorsQueries.getExcludedScanlatorsByMangaId(mangaId, ::ScanlatorFilterEntry)
        }
            .map { it.toSet() }
    }
    // KMK <--
}
