package tachiyomi.data.source

import kotlinx.coroutines.flow.Flow
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.source.model.SavedSearch
import tachiyomi.domain.source.repository.SavedSearchRepository

class SavedSearchRepositoryImpl(
    private val handler: DatabaseHandler,
) : SavedSearchRepository {

    override suspend fun getById(savedSearchId: Long): SavedSearch? {
        return handler.awaitOneOrNull { saved_searchQueries.selectById(savedSearchId, SavedSearchMapper::map) }
    }

    override suspend fun getBySourceId(sourceId: Long): List<SavedSearch> {
        return handler.awaitList { saved_searchQueries.selectBySource(sourceId, SavedSearchMapper::map) }
    }

    override fun getBySourceIdAsFlow(sourceId: Long): Flow<List<SavedSearch>> {
        return handler.subscribeToList { saved_searchQueries.selectBySource(sourceId, SavedSearchMapper::map) }
    }

    override suspend fun delete(savedSearchId: Long) {
        handler.await { saved_searchQueries.deleteById(savedSearchId) }
    }

    override suspend fun insert(savedSearch: SavedSearch): Long? {
        // KMK -->
        return handler.await(true) {
            val targetId = savedSearch.id.takeIf { it > 0 }

            val currentSavedSearches = handler.awaitList {
                saved_searchQueries.selectAll(SavedSearchMapper::map)
            }

            val duplicateExists = currentSavedSearches.any { currentSavedSearch ->
                currentSavedSearch.source == savedSearch.source &&
                    currentSavedSearch.name.equals(savedSearch.name, ignoreCase = true) &&
                    (targetId == null || currentSavedSearch.id != targetId)
            }

            if (duplicateExists) {
                return@await null
            }

            if (targetId != null) {
                saved_searchQueries.update(
                    name = savedSearch.name,
                    query = savedSearch.query,
                    filtersJson = savedSearch.filtersJson,
                    id = targetId,
                )
                val changes = saved_searchQueries.selectChanges().executeAsOne()
                if (changes > 0) {
                    targetId
                } else {
                    null
                }
            } else {
                handler.awaitOneExecutable(true) {
                    saved_searchQueries.insert(
                        savedSearch.source,
                        savedSearch.name,
                        savedSearch.query,
                        savedSearch.filtersJson,
                    )
                    saved_searchQueries.selectLastInsertedRowId()
                }
            }
        }
        // KMK <--
    }

    override suspend fun insertAll(savedSearch: List<SavedSearch>) {
        handler.await(true) {
            savedSearch.forEach {
                saved_searchQueries.insert(
                    it.source,
                    it.name,
                    it.query,
                    it.filtersJson,
                )
            }
        }
    }
}
