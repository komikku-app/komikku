package mihon.feature.migration.list

import android.util.Log
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mihon.domain.migration.usecases.MigrateMangaUseCase
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.feature.migration.list.models.MigratingManga
import mihon.feature.migration.list.models.MigratingManga.SearchResult
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import kotlin.time.Duration.Companion.seconds

class MigrationListScreenModelTest {

    // Like an extension calling TODO()
    private val error = NotImplementedError("extension")

    private val current = Manga.create().copy(id = 1L, source = CURRENT_SOURCE_ID, url = "/current", ogTitle = TITLE)
    private val target = Manga.create().copy(id = 2L, source = TARGET_SOURCE_ID, url = "/target", ogTitle = TITLE)

    private val currentSource = source(CURRENT_SOURCE_ID)
    private val targetSource = source(TARGET_SOURCE_ID)

    private val sourcePreferences = mockk<SourcePreferences> {
        every { enabledLanguages } returns InMemoryPreference("languages", null, setOf("en"))
        every { migrationSources } returns InMemoryPreference("sources", null, listOf(TARGET_SOURCE_ID))
        every { migrationHideUnmatched } returns InMemoryPreference("hide_unmatched", null, false)
        every { migrationHideWithoutUpdates } returns InMemoryPreference("hide_without_updates", null, false)
        every { migrationPrioritizeByChapters } returns InMemoryPreference("by_chapters", null, false)
        every { migrationDeepSearchMode } returns InMemoryPreference("deep_search", null, false)
    }
    private val sourceManager = mockk<SourceManager> {
        every { getOrStub(CURRENT_SOURCE_ID) } returns currentSource
        every { getOrStub(TARGET_SOURCE_ID) } returns targetSource
        every { get(TARGET_SOURCE_ID) } returns targetSource
    }
    private val getManga = mockk<GetManga> {
        coEvery { await(current.id) } returns current
        coEvery { await(target.id) } returns target
    }
    private val getChaptersByMangaId = mockk<GetChaptersByMangaId> {
        coEvery { await(any(), any()) } returns emptyList()
    }
    private val networkToLocalManga = mockk<NetworkToLocalManga> {
        coEvery { this@mockk(any<Manga>(), any()) } returns target
    }

    // Fails the way an extension's Error does: UpdateMangaFromRemote returns it as the failure
    private val updateMangaFromRemote = mockk<UpdateMangaFromRemote> {
        coEvery { this@mockk(any<Manga>(), any(), any(), any(), any(), any()) } returns Result.failure(error)
        coEvery { this@mockk(any<Source>(), any(), any(), any(), any(), any(), any()) } returns Result.failure(error)
    }

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        // screenModelScope runs on the main dispatcher
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // Naming a title's source reads the source preferences from Injekt
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply { addSingleton(sourcePreferences) }
        // XLog isn't set up in unit tests, so logging a source's Error falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
        Injekt = previousInjekt
        Dispatchers.resetMain()
    }

    @Test
    fun `a search that throws an Error counts as not found and is logged`() = runBlocking<Unit> {
        coEvery { targetSource.getSearchManga(any(), any(), any()) } throws error

        val migrating = migratingManga(screenModel())

        withTimeout(10.seconds) { migrating.searchResult.first { it != SearchResult.Searching } } shouldBe
            SearchResult.NotFound
        verify { Log.println(Log.ERROR, any(), match { it.startsWith("Migration search failed in ") }) }
    }

    @Test
    fun `a match whose chapters and cover fail with an Error is still found`() = runBlocking<Unit> {
        coEvery { targetSource.getSearchManga(any(), any(), any()) } returns MangasPage(
            listOf(
                SManga.create().apply {
                    url = target.url
                    title = TITLE
                },
            ),
            hasNextPage = false,
        )

        val migrating = migratingManga(screenModel())

        withTimeout(10.seconds) { migrating.searchResult.first { it != SearchResult.Searching } }
            .shouldBeInstanceOf<SearchResult.Success>()
            .manga.id shouldBe target.id
        // The match has no cover, so its details are fetched too
        coVerify { updateMangaFromRemote(target, true, false, true, any(), any()) }
    }

    @Test
    fun `a failed source keeps an unmatched title even when unmatched are hidden`() = runBlocking<Unit> {
        every { sourcePreferences.migrationHideUnmatched } returns
            InMemoryPreference("hide_unmatched", null, true)
        coEvery { targetSource.getSearchManga(any(), any(), any()) } throws error

        val model = screenModel()
        val migrating = migratingManga(model)

        withTimeout(10.seconds) { migrating.searchResult.first { it != SearchResult.Searching } } shouldBe
            SearchResult.NotFound
        // A failed search is not a missing match: keep the title so the user can retry it
        withTimeout(10.seconds) {
            model.state.first { it.items.isEmpty() || it.finishedCount == 1 }
        }
        model.state.value.items.map { it.manga.id } shouldBe listOf(current.id)
    }

    @Test
    fun `a title picked by hand whose chapters fail with an Error shows as not found`() = runBlocking<Unit> {
        val model = screenModel(runManually = true)
        val migrating = migratingManga(model)
        val missingChapters = CompletableDeferred<Unit>()

        model.useMangaForMigration(current.id, target.id) { missingChapters.complete(Unit) }

        // Called after the result is set
        withTimeout(10.seconds) { missingChapters.await() }
        migrating.searchResult.value shouldBe SearchResult.NotFound
    }

    private fun screenModel(runManually: Boolean = false) = MigrationListScreenModel(
        mangaIds = listOf(current.id),
        extraSearchQuery = null,
        runManually = runManually,
        preferences = sourcePreferences,
        sourceManager = sourceManager,
        getManga = getManga,
        networkToLocalManga = networkToLocalManga,
        getChaptersByMangaId = getChaptersByMangaId,
        migrateManga = mockk<MigrateMangaUseCase>(),
        updateMangaFromRemote = updateMangaFromRemote,
    )

    private suspend fun migratingManga(model: MigrationListScreenModel): MigratingManga = withTimeout(10.seconds) {
        model.state.first { it.items.isNotEmpty() }.items.single()
    }

    private fun source(id: Long) = mockk<Source> {
        every { this@mockk.id } returns id
        every { name } returns "Source $id"
        every { lang } returns "en"
        every { getFilterList() } returns FilterList()
    }

    private companion object {
        const val CURRENT_SOURCE_ID = 10L
        const val TARGET_SOURCE_ID = 20L
        const val TITLE = "Some title"
    }
}
