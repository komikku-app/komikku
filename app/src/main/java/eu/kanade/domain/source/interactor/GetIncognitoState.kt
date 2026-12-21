package eu.kanade.domain.source.interactor

import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.isIncognitoModeEnabled
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import tachiyomi.domain.source.service.SourceManager

class GetIncognitoState(
    private val basePreferences: BasePreferences,
    private val sourcePreferences: SourcePreferences,
    private val sourceManager: SourceManager,
) {
    fun await(sourceId: Long?): Boolean {
        if (basePreferences.incognitoMode.get()) return true
        if (sourceId == null) return false
        // KMK -->
        return sourceManager.get(sourceId)?.isIncognitoModeEnabled() == true
        // KMK <--
    }

    // KMK -->
    /**
     * Like [await], but for an entry: a merged entry is incognito when any of its child sources' extensions is
     * incognito, since the merged source itself belongs to no extension.
     */
    suspend fun await(sourceId: Long?, mangaId: Long): Boolean {
        if (await(sourceId)) return true
        if (sourceId != MERGED_SOURCE_ID) return false
        val incognitoExtensions = sourcePreferences.incognitoExtensions.get()
        return sourceManager.getMergedSources(mangaId)
            // The list includes the merged entry's own reference to MergedSource
            .any { it.id != MERGED_SOURCE_ID && it.isIncognitoModeEnabled(incognitoExtensions) }
    }
    // KMK <--

    fun subscribe(sourceId: Long?): Flow<Boolean> {
        if (sourceId == null) return basePreferences.incognitoMode.changes()

        return combine(
            basePreferences.incognitoMode.changes(),
            sourcePreferences.incognitoExtensions.changes(),
        ) { incognito, incognitoExtensions ->
            // KMK -->
            incognito || sourceManager.get(sourceId)?.isIncognitoModeEnabled(incognitoExtensions) == true
            // KMK <--
        }
            .distinctUntilChanged()
    }
}
