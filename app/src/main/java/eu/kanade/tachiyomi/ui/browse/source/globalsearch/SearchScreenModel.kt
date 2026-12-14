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
    // The running search's results channel and the collector's not-yet-written batch, kept so a filter
    // switch with the same query can drain queued results instead of refetching their sources.
    private var resultsChannel: Channel<Pair<Source, SearchItemResult>>? = null
    private var resultsQuery: String? = null
    private val drainLock = Any()

    @Volatile
    private var pendingBatch: Map<Source, SearchItemResult> = emptyMap()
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
        // Drain what the cancelled search produced but had not written yet, so those sources keep their
        // results in the reuse map below instead of being fetched again.
        val drainedResults = if (sameQuery) drainQueuedResults() else emptyMap()
        val searchId = ++lastSearchId
        // KMK <--

        val sources = getSelectedSources()

        // Reuse previous results if possible
        if (sameQuery) {
            // KMK -->
            val existingResults = state.value.items + drainedResults
            // KMK <--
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

        // KMK -->
        // Created and published here, on the calling thread, so a drain can never pick up the previous
        // search's channel (and its results) before this search's job gets to run.
        val results = Channel<Pair<Source, SearchItemResult>>(Channel.UNLIMITED)
        resultsChannel = results
        resultsQuery = query
        pendingBatch = emptyMap()
        // KMK <--

        searchJob = ioCoroutineScope.launch {
            // KMK -->
            // Sources hand their results to a single collector, which adds them to the state in batches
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

                        // KMK -->
                        // Under drainLock with the active check, so a result cannot slip into the old
                        // channel after a filter switch drained it.
                        synchronized(drainLock) {
                            if (isActive) {
                                results.trySend(source to SearchItemResult.Success(titles))
                            }
                        }
                        // KMK <--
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
                        // KMK -->
                        synchronized(drainLock) {
                            if (isActive) {
                                results.trySend(source to SearchItemResult.Error(e))
                            }
                        }
                        // KMK <--
                    }
                }
            }
                .awaitAll()
            // KMK -->
            // The closed channel stays in resultsChannel until the next search replaces it synchronously:
            // its remaining entries are exactly what a filter switch drains, and clearing the field here
            // would make them unreachable while the collector is still draining the channel.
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
            // Published incrementally (a snapshot copy per result), so a filter switch draining at any
            // point in this loop sees every result already taken from the channel.
            var published = batch.toMap()
            pendingBatch = published
            while (true) {
                batch += results.tryReceive().getOrNull() ?: break
                published = batch.toMap()
                pendingBatch = published
            }
            putItems(batch, searchId)
            // Only the collector that published this batch clears it: a newer collector may own it by now.
            if (pendingBatch === published) {
                pendingBatch = emptyMap()
            }
            delay(RESULTS_BATCH_INTERVAL)
        }
    }

    /**
     * Results the running search already produced but has not written to the state yet: the collector's
     * pending batch plus everything still queued in its channel. Draining races the collector, which is
     * fine: each queued result goes to exactly one consumer, anything the collector then writes for the
     * replaced search is dropped by its search-id check, and the drained copy is merged into the new
     * search's reused results by the caller.
     */
    internal fun drainQueuedResults(): Map<Source, SearchItemResult> {
        // Only results of the current query may be reused; the channel is published synchronously with
        // its query in search(), so a stale channel can never be drained into a new query's items.
        if (resultsQuery != lastQuery) return emptyMap()
        return synchronized(drainLock) {
            val drained = pendingBatch.toMutableMap()
            val channel = resultsChannel
            if (channel != null) {
                while (true) {
                    val (source, result) = channel.tryReceive().getOrNull() ?: break
                    drained[source] = result
                }
            }
            pendingBatch = emptyMap()
            drained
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
        // KMK <--
    ) {
        val progress: Int = items.count { it.value !is SearchItemResult.Loading }
        val total: Int = items.size
        val filteredItems = items.filter { (_, result) -> result.isVisible(onlyShowHasResults) }
            .toImmutableMap()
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
