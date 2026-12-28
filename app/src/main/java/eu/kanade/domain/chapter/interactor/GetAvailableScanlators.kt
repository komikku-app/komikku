package eu.kanade.domain.chapter.interactor

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tachiyomi.domain.chapter.model.ScanlatorFilterEntry
import tachiyomi.domain.chapter.repository.ChapterRepository

class GetAvailableScanlators(
    private val repository: ChapterRepository,
) {

    // KMK -->
    private fun List<String>.cleanupAvailableScanlators(): Set<ScanlatorFilterEntry> {
        return mapNotNull { it.ifBlank { null } }
            .mapTo(mutableSetOf()) { ScanlatorFilterEntry(it) }
    }

    private fun List<ScanlatorFilterEntry>.cleanupMergedScanlators(): Set<ScanlatorFilterEntry> {
        return filter { it.scanlator.isNotBlank() }.toSet()
    }
    // KMK <--

    // KMK -->
    suspend fun await(mangaId: Long): Set<ScanlatorFilterEntry> {
        return repository.getScanlatorsByMangaId(mangaId)
            .cleanupAvailableScanlators()
    }

    fun subscribe(mangaId: Long): Flow<Set<ScanlatorFilterEntry>> {
        return repository.getScanlatorsByMangaIdAsFlow(mangaId)
            .map { it.cleanupAvailableScanlators() }
    }
    // KMK <--

    // SY -->
    // KMK -->
    suspend fun awaitMerge(mangaId: Long): Set<ScanlatorFilterEntry> {
        return repository.getScanlatorEntriesByMergeId(mangaId)
            .cleanupMergedScanlators()
    }

    fun subscribeMerge(mangaId: Long): Flow<Set<ScanlatorFilterEntry>> {
        return repository.getScanlatorEntriesByMergeIdAsFlow(mangaId)
            .map { it.cleanupMergedScanlators() }
    }
    // KMK <--
    // SY <--
}
