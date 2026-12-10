package exh.ui.smartsearch

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.tachiyomi.ui.browse.source.SourcesScreen
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import mihon.feature.migration.list.search.SmartSourceSearchEngine
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class SmartSearchScreenModel(
    sourceId: Long,
    private val config: SourcesScreen.SmartSearchConfig,
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    sourceManager: SourceManager = Injekt.get(),
) : StateScreenModel<SmartSearchScreenModel.SearchResults?>(null) {
    private val smartSearchEngine = SmartSourceSearchEngine(null)

    val source = sourceManager.getOrStub(sourceId)

    init {
        screenModelScope.launchIO {
            val result = try {
                val resultManga = smartSearchEngine.deepSearch(source, config.origTitle)
                if (resultManga != null) {
                    val localManga = networkToLocalManga(resultManga)
                    SearchResults.Found(localManga)
                } else {
                    SearchResults.NotFound
                }
                // KMK -->
                // Throwable, not Exception: an Error from the extension's search (TODO(), a class missing from the app)
                // would crash the app
            } catch (e: Throwable) {
                // KMK <--
                if (e is CancellationException) {
                    throw e
                } else {
                    // KMK -->
                    // Only a generic error is shown, so log an Error's stack trace
                    if (e is Error) {
                        this@SmartSearchScreenModel.xLogE(
                            "Smart search failed in ${source.name} (${source.lang}, ${source.id})",
                            e,
                        )
                    }
                    // KMK <--
                    SearchResults.Error
                }
            }

            mutableState.value = result
        }
    }

    sealed class SearchResults {
        data class Found(val manga: Manga) : SearchResults()
        data object NotFound : SearchResults()
        data object Error : SearchResults()
    }
}
