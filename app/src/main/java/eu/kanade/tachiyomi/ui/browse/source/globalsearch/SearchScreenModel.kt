package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.produceState
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.lang.toBlacklistNormalizedTitle
import exh.log.xLogE
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.domain.manga.model.toDomainManga
import tachiyomi.core.common.preference.toggle
import tachiyomi.core.common.util.QuerySanitizer.sanitize
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

abstract class SearchScreenModel(
    initialState: State = State(),
    sourcePreferences: SourcePreferences = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val preferences: SourcePreferences = Injekt.get(),
) : StateScreenModel<SearchScreenModel.State>(initialState) {

    private val coroutineDispatcher = Dispatchers.IO.limitedParallelism(5)
    private var searchJob: Job? = null

    // KMK -->
    // Numbers the searches, so a batch from one that a newer search replaced is never written into its items
    private var lastSearchId = 0
    // KMK <--

    private val enabledLanguages = sourcePreferences.enabledLanguages.get()
    private val disabledSources = sourcePreferences.disabledSources.get()
    protected val pinnedSources = sourcePreferences.pinnedSources.get()

    // KMK -->
    // Sort keys are built once per source: building them on every comparison of every sort pinned
    // the CPU when hundreds of sources returned results
    private val pinnedSourceIds = pinnedSources.mapNotNullTo(HashSet()) { it.toLongOrNull() }
    // Parsed once too: getEnabledSources() runs on the main thread each time the search screen recomposes
    private val disabledSourceIds = disabledSources.mapNotNullTo(HashSet()) { it.toLongOrNull() }
    // Keyed by instance, not ID, so a source replaced by an extension update gets its new name
    private val sourceSortNames = ConcurrentHashMap<Source, String>()

    protected val Source.isPinned: Boolean
        get() = id in pinnedSourceIds

    private val Source.sortName: String
        get() = sourceSortNames.getOrPut(this) { "${name.lowercase()} ($lang)" }
    // KMK <--

    private var lastQuery: String? = null
    private var lastSourceFilter: SourceFilter? = null

    protected var extensionFilter: String? = null

    open val sortComparator = { map: Map<Source, SearchItemResult> ->
        compareBy<Source>(
            { (map[it] as? SearchItemResult.Success)?.isEmpty ?: true },
            // KMK -->
            { !it.isPinned },
            { it.sortName },
            // toSortedMap() drops keys that compare equal, so sources sharing a name and language need a unique tie-breaker
            { it.id },
            // KMK <--
        )
    }

    init {
        screenModelScope.launch {
            preferences.globalSearchFilterState.changes().collectLatest { state ->
                mutableState.update { it.copy(onlyShowHasResults = state) }
            }
        }
        // KMK -->
        screenModelScope.launch {
            preferences.globalSearchPinnedState.changes().collectLatest { state ->
                mutableState.update { it.copy(sourceFilter = state) }
            }
        }

        mutableState.update { it.copy(blacklistedTitles = preferences.blacklistedTitles()) }

        screenModelScope.launch {
            preferences.blacklistedTitlesChanges().collectLatest { blacklistedTitles ->
                mutableState.update { it.copy(blacklistedTitles = blacklistedTitles) }
            }
        }
        // KMK <--
    }

    @Composable
    fun getManga(initialManga: Manga): androidx.compose.runtime.State<Manga> {
        return produceState(initialValue = initialManga) {
            getManga.subscribe(initialManga.url, initialManga.source)
                .filterNotNull()
                .collectLatest { manga ->
                    value = manga
                }
        }
    }

    open fun getEnabledSources(): List<Source> {
        return sourceManager.getVisibleSources()
            // KMK -->
            .filter { it.lang in enabledLanguages && it.id !in disabledSourceIds }
            // KMK <--
            .sortedWith(
                compareBy(
                    // KMK -->
                    // Runs on the main thread each time the search screen recomposes, through hasPinnedSources()
                    { !it.isPinned },
                    { it.sortName },
                    // KMK <--
                ),
            )
    }

    // KMK -->
    fun hasPinnedSources(): Boolean = getEnabledSources().any { it.isPinned }

    fun shouldPinnedSourcesHidden() {
        if (!hasPinnedSources()) {
            preferences.globalSearchPinnedState.set(SourceFilter.All)
        }
    }
    // KMK <--

    private fun getSelectedSources(): List<Source> {
        val enabledSources = getEnabledSources()

        val filter = extensionFilter
        if (filter.isNullOrEmpty()) {
            return enabledSources
        }

        // SY -->
        val filteredSourceIds = extensionManager.installedExtensionsFlow.value
            .filter { it.pkgName == filter }
            .flatMap { it.sources }
            .map { it.id }
        return enabledSources.filter { it.id in filteredSourceIds }
        // SY <--
    }

    fun updateSearchQuery(query: String?) {
        mutableState.update { it.copy(searchQuery = query) }
    }

    fun setSourceFilter(filter: SourceFilter) {
        preferences.globalSearchPinnedState.set(filter)
        search()
    }

    fun toggleFilterResults() {
        preferences.globalSearchFilterState.toggle()
    }

    fun search() {
        val query = state.value.searchQuery
        val sourceFilter = state.value.sourceFilter

        if (query.isNullOrBlank()) return

        val sameQuery = this.lastQuery == query
        if (sameQuery && this.lastSourceFilter == sourceFilter) return

        this.lastQuery = query
        this.lastSourceFilter = sourceFilter

        searchJob?.cancel()
        // KMK -->
        val searchId = ++lastSearchId
        // KMK <--

        val sources = getSelectedSources()

        // Reuse previous results if possible
        if (sameQuery) {
            val existingResults = state.value.items
            updateItems(
                sources
                    .associateWith { existingResults[it] ?: SearchItemResult.Loading }
                    .toPersistentMap(),
                // KMK -->
                searchId,
                // KMK <--
            )
        } else {
            updateItems(
                sources
                    .associateWith { SearchItemResult.Loading }
                    .toPersistentMap(),
                // KMK -->
                searchId,
                // KMK <--
            )
        }

        searchJob = ioCoroutineScope.launch {
            // KMK -->
            // Sources hand their results to a single collector, which adds them to the state in batches
            val results = Channel<Pair<Source, SearchItemResult>>(Channel.UNLIMITED)
            launch { collectResults(results, searchId) }
            // KMK <--
            sources.map { source ->
                async {
                    if (state.value.items[source] !is SearchItemResult.Loading) {
                        return@async
                    }

                    try {
                        val page = withContext(coroutineDispatcher) {
                            source.getSearchManga(1, query.sanitize(), source.getFilterList())
                        }

                        val titles = page.mangas
                            .map { it.toDomainManga(source.id) }
                            .distinctBy { it.url }
                            .let { networkToLocalManga(it) }

                        if (isActive) {
                            // KMK -->
                            results.send(source to SearchItemResult.Success(titles))
                            // KMK <--
                        }
                        // KMK -->
                        // Throwable, not Exception: an Error from an extension (TODO(), a class missing from the app)
                        // would fail the whole search and crash the app. A cancelled search sends nothing, as before.
                    } catch (e: Throwable) {
                        // Unlike a failed request, an Error is a bug in the extension or a mismatch with the app.
                        // Only its message is shown, so log its stack trace, which the crash it used to cause kept.
                        if (e is Error) {
                            this@SearchScreenModel.xLogE(
                                "Search failed in ${source.name} (${source.lang}, ${source.id})",
                                e,
                            )
                        }
                        // KMK <--
                        if (isActive) {
                            // KMK -->
                            results.send(source to SearchItemResult.Error(e))
                            // KMK <--
                        }
                    }
                }
            }
                .awaitAll()
            // KMK -->
            results.close()
            // KMK <--
        }
    }

    private fun updateItems(
        items: Map<Source, SearchItemResult>,
        // KMK -->
        searchId: Int,
        // KMK <--
    ) {
        mutableState.update {
            it.copy(
                items = items
                    .toSortedMap(sortComparator(items))
                    .toPersistentMap(),
                // KMK -->
                searchId = searchId,
                // KMK <--
            )
        }
    }

    // KMK -->
    /**
     * Adds each search result from [results] to the state until the channel is closed. Results that
     * arrive together are sorted into the list at once, and the list changes at most once per
     * [RESULTS_BATCH_INTERVAL]. [searchId] is the search the results belong to.
     *
     * Adding and sorting each result in its own `mutableState.update` made hundreds of sources finishing
     * together retry the sort on every IO thread, pinning the CPU, and recomposed the list once per source.
     */
    private suspend fun collectResults(results: ReceiveChannel<Pair<Source, SearchItemResult>>, searchId: Int) {
        for ((source, result) in results) {
            val batch = mutableMapOf(source to result)
            while (true) {
                batch += results.tryReceive().getOrNull() ?: break
            }
            putItems(batch, searchId)
            delay(RESULTS_BATCH_INTERVAL)
        }
    }

    private fun putItems(results: Map<Source, SearchItemResult>, searchId: Int) {
        // Read the items inside update {} so a result is never lost to another update (mihonapp/mihon#4037).
        // The collector is the only writer of the items during a search, so the sort only runs again when
        // another part of the state (the query being typed, a filter) changes at the same moment.
        mutableState.update { currentState ->
            // A batch from a search that a newer one replaced is dropped instead of being mixed into its results.
            // Checking the state's search ID inside update {} holds even when the new search wrote items equal to
            // the ones this batch read, which leaves the compare-and-set nothing to conflict with.
            if (currentState.searchId != searchId) return@update currentState
            val newItems = currentState.items.putAll(results)
            currentState.copy(
                items = newItems
                    .toSortedMap(sortComparator(newItems))
                    .toPersistentMap(),
            )
        }
    }
    // KMK <--

    fun setMigrateDialog(currentId: Long, target: Manga) {
        screenModelScope.launchIO {
            val current = getManga.await(currentId) ?: return@launchIO
            mutableState.update { it.copy(dialog = Dialog.Migrate(target, current)) }
        }
    }

    fun clearDialog() {
        mutableState.update { it.copy(dialog = null) }
    }

    @Immutable
    data class State(
        val from: Manga? = null,
        val searchQuery: String? = null,
        val sourceFilter: SourceFilter = SourceFilter.PinnedOnly,
        val onlyShowHasResults: Boolean = false,
        val items: PersistentMap<Source, SearchItemResult> = persistentMapOf(),
        val dialog: Dialog? = null,
        // KMK -->
        // The search the items belong to
        val searchId: Int = 0,
        val blacklistedTitles: Set<String> = emptySet(),
        // KMK <--
    ) {
        val progress: Int = items.count { it.value !is SearchItemResult.Loading }
        val total: Int = items.size
        // KMK -->
        val filteredItems = items.mapValues { (_, result) ->
            if (result is SearchItemResult.Success && blacklistedTitles.isNotEmpty()) {
                result.copy(
                    result = result.result.filter { manga ->
                        manga.title.toBlacklistNormalizedTitle() !in blacklistedTitles
                    },
                )
            } else {
                result
            }
        }.filter { (_, result) -> result.isVisible(onlyShowHasResults) }
            .toImmutableMap()
        // KMK <--
    }

    sealed interface Dialog {
        data class Migrate(val target: Manga, val current: Manga) : Dialog
    }

    // KMK -->
    internal companion object {
        val RESULTS_BATCH_INTERVAL = 200.milliseconds
    }
    // KMK <--
}

enum class SourceFilter {
    All,
    PinnedOnly,
}

sealed interface SearchItemResult {
    data object Loading : SearchItemResult

    data class Error(
        val throwable: Throwable,
    ) : SearchItemResult

    data class Success(
        val result: List<Manga>,
    ) : SearchItemResult {
        val isEmpty: Boolean
            get() = result.isEmpty()
    }

    fun isVisible(onlyShowHasResults: Boolean): Boolean {
        return !onlyShowHasResults || (this is Success && !this.isEmpty)
    }
}
