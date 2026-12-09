package eu.kanade.tachiyomi.ui.browse.source.globalsearch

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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class SearchScreenModelTest {

    @BeforeEach
    fun setUp() {
        // screenModelScope runs on the main dispatcher
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `results of sources finishing together are all kept, in sorted order`() = runBlocking<Unit> {
        // Every source waits at the gate, so they all return their results at the same time
        val gate = CompletableDeferred<Unit>()
        val waiting = AtomicInteger()
        val sources = List(SOURCE_COUNT) { i ->
            FakeSource(
                id = 1_000L + i,
                // Each pair of sources shares a name (in a different case) and a language, so only the ID tells them apart
                name = if (i % 2 == 0) "Source ${i / 2}" else "SOURCE ${i / 2}",
                lang = if (i / 2 % 3 == 0) "all" else "en",
                fails = i % 5 == 4,
                urls = if (i % 4 == 0) emptyList() else listOf("/manga/$i"),
                pinned = i % 7 == 0,
            ) {
                waiting.incrementAndGet()
                gate.await()
            }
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

        val expectedOrder = sources.sortedWith(
            compareBy<FakeSource>(
                { it.fails || it.urls.isEmpty() },
                { !it.pinned },
                { "${it.name.lowercase()} (${it.lang})" },
                { it.id },
            ),
        )
        items.keys.map { it.id } shouldBe expectedOrder.map { it.id }
        items.forEach { (source, result) ->
            source as FakeSource
            if (source.fails) {
                result.shouldBeInstanceOf<SearchItemResult.Error>()
            } else {
                result.shouldBeInstanceOf<SearchItemResult.Success>().result.map { it.url } shouldBe source.urls
            }
        }
        // One sort when the search starts, then one per batch of results: never one again for a retry, nor one
        // per result. The collector waits RESULTS_BATCH_INTERVAL after each batch, so every batch after the
        // first took at least that long.
        val maxBatches = 1 + (elapsed / SearchScreenModel.RESULTS_BATCH_INTERVAL).toInt()
        model.sortCount.get() shouldBeLessThanOrEqual 1 + maxBatches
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

        override val sortComparator = { map: Map<Source, SearchItemResult> ->
            sortCount.incrementAndGet()
            super.sortComparator(map)
        }
    }

    private class FakeSource(
        override val id: Long,
        override val name: String,
        override val lang: String,
        val fails: Boolean,
        val urls: List<String>,
        val pinned: Boolean,
        private val beforeResult: suspend () -> Unit,
    ) : Source {
        override val supportsLatest = false

        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
            beforeResult()
            if (fails) throw IOException("$name failed")
            return MangasPage(urls.map { url -> SManga.create().also { it.url = url } }, hasNextPage = false)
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

        private fun sourcePreferences(pinnedIds: Set<String>) = mockk<SourcePreferences> {
            every { enabledLanguages } returns preference(setOf("all", "en"))
            every { disabledSources } returns preference(emptySet())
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
