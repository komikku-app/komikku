package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import android.util.Log
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class SearchScreenModelTest {

    @BeforeEach
    fun setUp() {
        // screenModelScope runs on the main dispatcher
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // XLog isn't set up in unit tests, so logging a source's Error falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
        Dispatchers.resetMain()
    }

    @Test
    fun `results of sources finishing together are all kept, in sorted order`() = runBlocking<Unit> {
        // Every source waits at the gate, so they all return their results at the same time
        val gate = CompletableDeferred<Unit>()
        val waiting = AtomicInteger()
        val sources = createSources { _, _ ->
            waiting.incrementAndGet()
            gate.await()
        }
        val model = TestSearchScreenModel(sources)

        var elapsed = Duration.ZERO
        val items = try {
            model.updateSearchQuery("query")
            model.search()
            withTimeout(10.seconds) {
                while (waiting.get() < SOURCE_COUNT) delay(10)
            }
            // Marked before the gate opens, so no batch is applied before it
            val released = TimeSource.Monotonic.markNow()
            gate.complete(Unit)
            withTimeout(10.seconds) {
                model.state.first { it.progress == SOURCE_COUNT }.items
            }.also { elapsed = released.elapsedNow() }
        } finally {
            // Lets the sources finish if the test failed before opening the gate
            gate.complete(Unit)
        }

        items.shouldBeResultsOf(sources, "query")
        // The sources that threw an Error are logged, with the source; the ones whose request failed are not
        verify(exactly = sources.count { it.throwsError }) { Log.println(Log.ERROR, any(), any()) }
        verify(exactly = sources.count { it.throwsError }) {
            Log.println(Log.ERROR, any(), match { it.startsWith("Search failed in ") })
        }
        // One sort when the search starts, then one per batch of results: never one again for a retry, nor one
        // per result. The collector waits RESULTS_BATCH_INTERVAL after each batch, so every batch after the
        // first took at least that long.
        val maxBatches = 1 + (elapsed / SearchScreenModel.RESULTS_BATCH_INTERVAL).toInt()
        model.sortCount.get() shouldBeLessThanOrEqual 1 + maxBatches
    }

    @Test
    fun `a new search replaces the results of the search it cancels`() = runBlocking<Unit> {
        // Half of the sources hold the first search at the gate, so it is still running when the second one starts
        val gate = CompletableDeferred<Unit>()
        val sources = createSources { index, query ->
            if (query == "first" && index % 2 == 1) gate.await()
        }
        val model = TestSearchScreenModel(sources)

        val items = try {
            model.updateSearchQuery("first")
            model.search()
            // Start the second search as soon as the first one's results begin to land, while more are queued
            withTimeout(10.seconds) {
                model.state.first { it.progress > 0 }
            }
            model.updateSearchQuery("second")
            model.search()
            gate.complete(Unit)
            withTimeout(10.seconds) {
                model.state.first { it.progress == SOURCE_COUNT }.items
            }
        } finally {
            gate.complete(Unit)
        }

        items.shouldBeResultsOf(sources, "second")
    }

    @Test
    fun `switching the filter with the same query keeps queued results without refetching`() = runBlocking<Unit> {
        // Even sources hold at the gate; odd ones land first and form the collector's first batch
        val gate = CompletableDeferred<Unit>()
        val calls = ConcurrentHashMap<Int, Int>()
        val passedGate = AtomicInteger()
        val sources = createSources { index, _ ->
            calls.merge(index, 1) { a, b -> a + b }
            if (index % 2 == 0) {
                gate.await()
                passedGate.incrementAndGet()
            }
        }
        val model = TestSearchScreenModel(sources)
        // Hold the collector inside its first putItems (sort #2; #1 is the initial items): its published
        // batch is unwritten, and gated results can only queue in the channel behind it — deterministically.
        val batchHeld = CountDownLatch(1)
        val releaseBatch = CountDownLatch(1)
        model.beforeSort = {
            if (model.sortCount.get() == 2) {
                batchHeld.countDown()
                releaseBatch.await(10, TimeUnit.SECONDS)
            }
        }

        try {
            model.updateSearchQuery("query")
            model.search()
            check(batchHeld.await(10, TimeUnit.SECONDS)) { "collector never reached its first batch" }
            gate.complete(Unit)
            // Wait until every gated pinned source has passed the gate; the held collector cannot drain
            // the channel meanwhile, so their results stay queued until the switch below.
            val gatedPinned = sources.indices.count { it % 2 == 0 && it % 7 == 0 }
            withTimeout(10.seconds) {
                while (passedGate.get() < gatedPinned) delay(10)
            }
            delay(50) // settle: let the passed-gate sources finish mapping and send (collector still held)
            model.setSourceFilterState(SourceFilter.All)
            model.search()
            releaseBatch.countDown()
            withTimeout(10.seconds) {
                model.state.first { it.progress == SOURCE_COUNT }
            }
        } finally {
            gate.complete(Unit)
            releaseBatch.countDown()
        }

        // Every source was fetched exactly once: queued pinned results were drained, not refetched
        sources.forEachIndexed { index, _ ->
            require((calls[index] ?: 0) == 1) { "source $index fetched ${calls[index]} times" }
        }
    }

    @Test
    fun `draining while the collector has published but not written keeps results without refetching`() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val calls = ConcurrentHashMap<Int, Int>()
        val passedGate = AtomicInteger()
        val sources = createSources { index, _ ->
            calls.merge(index, 1) { a, b -> a + b }
            if (index % 2 == 0) {
                gate.await()
                passedGate.incrementAndGet()
            }
        }
        val model = TestSearchScreenModel(sources)
        val batchHeld = CountDownLatch(1)
        val releaseBatch = CountDownLatch(1)
        val holdOnce = AtomicBoolean(true)
        model.beforeBatchPublish = { _ ->
            if (holdOnce.compareAndSet(true, false)) {
                batchHeld.countDown()
                releaseBatch.await(10, TimeUnit.SECONDS)
            }
        }
        try {
            model.updateSearchQuery("query")
            model.search()
            check(batchHeld.await(10, TimeUnit.SECONDS)) { "collector never held for batch publish" }
            gate.complete(Unit)
            val gatedPinned = sources.indices.count { it % 2 == 0 && it % 7 == 0 }
            withTimeout(10.seconds) { while (passedGate.get() < gatedPinned) delay(10) }
            delay(50)
            model.setSourceFilterState(SourceFilter.All)
            model.search()
            releaseBatch.countDown()
            withTimeout(10.seconds) { model.state.first { it.progress == SOURCE_COUNT } }
        } finally {
            gate.complete(Unit)
            releaseBatch.countDown()
        }
        sources.forEachIndexed { index, _ ->
            require((calls[index] ?: 0) == 1) { "source $index fetched ${calls[index]} times" }
        }
    }

    @Test
    fun `draining while the collector has received but not published keeps results without refetching`() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val calls = ConcurrentHashMap<Int, Int>()
        val passedGate = AtomicInteger()
        val sources = createSources { index, _ ->
            calls.merge(index, 1) { a, b -> a + b }
            if (index % 2 == 0) {
                gate.await()
                passedGate.incrementAndGet()
            }
        }
        val model = TestSearchScreenModel(sources)
        val batchHeld = CountDownLatch(1)
        val releaseBatch = CountDownLatch(1)
        val holdOnce = AtomicBoolean(true)
        model.beforeReceive = {
            if (holdOnce.compareAndSet(true, false)) {
                batchHeld.countDown()
                releaseBatch.await(10, TimeUnit.SECONDS)
            }
        }
        try {
            model.updateSearchQuery("query")
            model.search()
            check(batchHeld.await(10, TimeUnit.SECONDS)) { "collector never held for receive" }
            gate.complete(Unit)
            val gatedCount = sources.indices.count { it % 2 == 0 }
            withTimeout(10.seconds) { while (passedGate.get() < gatedCount) delay(10) }
            delay(50)
            model.setSourceFilterState(SourceFilter.All)
            model.search()
            releaseBatch.countDown()
            withTimeout(10.seconds) { model.state.first { it.progress == SOURCE_COUNT } }
        } finally {
            gate.complete(Unit)
            releaseBatch.countDown()
        }
        sources.forEachIndexed { index, _ ->
            require((calls[index] ?: 0) == 1) { "source $index fetched ${calls[index]} times" }
        }
    }

    @Test
    fun `a batch the cancelled search is still writing is dropped`() = runBlocking<Unit> {
        // The second search's sources wait at the gate, so until it opens only the first search can write results
        val gate = CompletableDeferred<Unit>()
        val sources = createSources { _, query ->
            if (query == "second") gate.await()
        }
        val model = TestSearchScreenModel(sources)
        // Holds a batch of the first search's results inside update {}: the collector has taken it, but not written it yet
        val batchHeld = CompletableDeferred<Unit>()
        val releaseBatch = CountDownLatch(1)
        val holdOnce = AtomicBoolean(true)
        model.beforeSort = { items ->
            if (items.hasResultFor("first") && holdOnce.compareAndSet(true, false)) {
                batchHeld.complete(Unit)
                releaseBatch.await()
            }
        }

        val items = try {
            model.updateSearchQuery("first")
            model.search()
            withTimeout(10.seconds) {
                batchHeld.await()
            }
            model.updateSearchQuery("second")
            model.search()
            // The held write now retries against the second search's items, and must leave them as they are
            releaseBatch.countDown()
            withTimeoutOrNull(500.milliseconds) {
                model.state.first { it.items.hasResultFor("first") }
                    .items.filterValues { it.isFor("first") }.keys
            } shouldBe null
            gate.complete(Unit)
            withTimeout(10.seconds) {
                model.state.first { it.progress == SOURCE_COUNT }.items
            }
        } finally {
            releaseBatch.countDown()
            gate.complete(Unit)
        }

        items.shouldBeResultsOf(sources, "second")
    }

    @Test
    fun `a batch from a replaced search is dropped when the new search's items equal the old ones`() = runBlocking<Unit> {
        // Only source 1 answers the first search, and only after the query has changed, so its batch is taken
        // while every source is still loading and the query is already the second one
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val sources = createSources { index, query ->
            when {
                query == "second" -> secondGate.await()
                index == 1 -> firstGate.await()
                else -> never.await()
            }
        }
        val model = TestSearchScreenModel(sources)
        val batchHeld = CompletableDeferred<Unit>()
        val releaseBatch = CountDownLatch(1)
        val holdOnce = AtomicBoolean(true)
        model.beforeSort = { items ->
            if (items.hasResultFor("first") && holdOnce.compareAndSet(true, false)) {
                batchHeld.complete(Unit)
                releaseBatch.await()
            }
        }

        val items = try {
            model.updateSearchQuery("first")
            model.search()
            // The query changes before the first result lands, as when a new one is typed
            model.updateSearchQuery("second")
            firstGate.complete(Unit)
            withTimeout(10.seconds) {
                batchHeld.await()
            }
            // Every source is still loading, so the second search writes items equal to the ones the held batch read
            model.search()
            releaseBatch.countDown()
            withTimeoutOrNull(500.milliseconds) {
                model.state.first { it.items.hasResultFor("first") }
                    .items.filterValues { it.isFor("first") }.keys
            } shouldBe null
            secondGate.complete(Unit)
            withTimeout(10.seconds) {
                model.state.first { it.progress == SOURCE_COUNT }.items
            }
        } finally {
            releaseBatch.countDown()
            firstGate.complete(Unit)
            secondGate.complete(Unit)
            never.complete(Unit)
        }

        items.shouldBeResultsOf(sources, "second")
    }

    @Test
    fun `disabled sources are left out, and a pinned source counts only while it is enabled`() {
        val sources = createSources { _, _ -> }
        val pinned = sources.filter { it.pinned }
        val pinnedIds = pinned.map { "${it.id}" }.toSet()
        // Every third unpinned source and all pinned sources but one are disabled. An entry that isn't an ID is ignored.
        val disabledIds = sources.filter { !it.pinned && it.id % 3 == 0L }.map { "${it.id}" }.toSet() +
            pinned.drop(1).map { "${it.id}" } + "not-an-id"
        val model = TestSearchScreenModel(sources, sourcePreferences(pinnedIds, disabledIds))

        model.getEnabledSources().map { it.id } shouldBe sources
            .filter { "${it.id}" !in disabledIds }
            .sortedWith(compareBy({ !it.pinned }, { "${it.name.lowercase()} (${it.lang})" }))
            .map { it.id }
        model.hasPinnedSources() shouldBe true

        // With the last pinned source disabled too, no enabled source is pinned
        TestSearchScreenModel(sources, sourcePreferences(pinnedIds, disabledIds + "${pinned.first().id}"))
            .hasPinnedSources() shouldBe false
    }

    private fun Map<Source, SearchItemResult>.hasResultFor(query: String) = values.any { it.isFor(query) }

    private fun SearchItemResult.isFor(query: String) = when (this) {
        is SearchItemResult.Success -> result.any { it.url.endsWith("?q=$query") }
        is SearchItemResult.Error -> throwable.message?.endsWith(" for $query") == true
        SearchItemResult.Loading -> false
    }

    private fun Map<Source, SearchItemResult>.shouldBeResultsOf(sources: List<FakeSource>, query: String) {
        val expectedOrder = sources.sortedWith(
            compareBy<FakeSource>(
                { it.fails || it.paths.isEmpty() },
                { !it.pinned },
                { "${it.name.lowercase()} (${it.lang})" },
                { it.id },
            ),
        )
        keys.map { it.id } shouldBe expectedOrder.map { it.id }
        forEach { (source, result) ->
            source as FakeSource
            if (source.fails) {
                result.shouldBeInstanceOf<SearchItemResult.Error>().throwable.message shouldBe source.errorFor(query)
            } else {
                result.shouldBeInstanceOf<SearchItemResult.Success>().result.map { it.url } shouldBe
                    source.urlsFor(query)
            }
        }
    }

    private class TestSearchScreenModel(
        sources: List<FakeSource>,
        preferences: SourcePreferences = sourcePreferences(
            pinnedIds = sources.filter { it.pinned }.map { "${it.id}" }.toSet(),
        ),
    ) : SearchScreenModel(
        sourcePreferences = preferences,
        sourceManager = mockk { every { getVisibleSources() } returns sources },
        extensionManager = mockk(),
        networkToLocalManga = mockk<NetworkToLocalManga> {
            coEvery { this@mockk(any<List<Manga>>(), any()) } answers { firstArg() }
        },
        getManga = mockk(),
        preferences = preferences,
    ) {
        val sortCount = AtomicInteger()

        fun setSourceFilterState(filter: SourceFilter) {
            mutableState.update { it.copy(sourceFilter = filter) }
        }

        // Runs inside update {}, on the thread writing the items, before they are sorted
        @Volatile
        var beforeSort: (Map<Source, SearchItemResult>) -> Unit = {}

        override val sortComparator = { map: Map<Source, SearchItemResult> ->
            sortCount.incrementAndGet()
            beforeSort(map)
            super.sortComparator(map)
        }
    }

    private class FakeSource(
        override val id: Long,
        override val name: String,
        override val lang: String,
        val fails: Boolean,
        val throwsError: Boolean,
        val paths: List<String>,
        val pinned: Boolean,
        private val beforeResult: suspend (query: String) -> Unit,
    ) : Source {
        override val supportsLatest = false

        fun urlsFor(query: String) = paths.map { "$it?q=$query" }

        fun errorFor(query: String) = "$name failed for $query"

        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
            beforeResult(query)
            if (fails) throw if (throwsError) NotImplementedError(errorFor(query)) else IOException(errorFor(query))
            return MangasPage(urlsFor(query).map { url -> SManga.create().also { it.url = url } }, hasNextPage = false)
        }

        override suspend fun getPopularManga(page: Int): MangasPage = throw UnsupportedOperationException()

        override suspend fun getLatestUpdates(page: Int): MangasPage = throw UnsupportedOperationException()

        override suspend fun getMangaUpdate(
            manga: SManga,
            chapters: List<SChapter>,
            fetchDetails: Boolean,
            fetchChapters: Boolean,
        ): SMangaUpdate = throw UnsupportedOperationException()

        override suspend fun getPageList(chapter: SChapter): List<Page> = throw UnsupportedOperationException()

        override fun toString() = "$name ($lang) #$id"
    }

    companion object {
        private const val SOURCE_COUNT = 300

        private fun createSources(beforeResult: suspend (index: Int, query: String) -> Unit) = List(SOURCE_COUNT) { i ->
            FakeSource(
                id = 1_000L + i,
                // Each pair of sources shares a name (in a different case) and a language, so only the ID tells them apart
                name = if (i % 2 == 0) "Source ${i / 2}" else "SOURCE ${i / 2}",
                lang = if (i / 2 % 3 == 0) "all" else "en",
                fails = i % 5 == 4,
                // Like an extension calling TODO(): an Error, which must not crash the search
                throwsError = i % 10 == 9,
                paths = if (i % 4 == 0) emptyList() else listOf("/manga/$i"),
                pinned = i % 7 == 0,
            ) { query -> beforeResult(i, query) }
        }

        private fun sourcePreferences(pinnedIds: Set<String>, disabledIds: Set<String> = emptySet()) =
            mockk<SourcePreferences> {
                every { enabledLanguages } returns preference(setOf("all", "en"))
                every { disabledSources } returns preference(disabledIds)
                every { pinnedSources } returns preference(pinnedIds)
                every { globalSearchFilterState } returns preference(false)
                every { globalSearchPinnedState } returns preference(SourceFilter.All)
            }

        private fun <T> preference(value: T) = mockk<Preference<T>> {
            every { get() } returns value
            every { changes() } returns emptyFlow()
        }
    }
}
