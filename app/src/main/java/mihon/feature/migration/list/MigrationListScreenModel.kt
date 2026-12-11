package mihon.feature.migration.list

import androidx.annotation.FloatRange
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.getNameForMangaInfo
import exh.log.xLogE
import exh.source.MERGED_SOURCE_ID
import exh.util.ThrottleManager
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import logcat.LogPriority
import mihon.domain.migration.usecases.MigrateMangaUseCase
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.feature.migration.list.models.MigratingManga
import mihon.feature.migration.list.models.MigratingManga.SearchResult
import mihon.feature.migration.list.search.SmartSourceSearchEngine
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class MigrationListScreenModel(
    mangaIds: Collection<Long>,
    extraSearchQuery: String?,
    // KMK -->
    runManually: Boolean = false,
    // KMK <--
    val preferences: SourcePreferences = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val getChaptersByMangaId: GetChaptersByMangaId = Injekt.get(),
    private val migrateManga: MigrateMangaUseCase = Injekt.get(),
    private val updateMangaFromRemote: UpdateMangaFromRemote = Injekt.get(),
) : StateScreenModel<MigrationListScreenModel.State>(State()) {

    private val smartSearchEngine = SmartSourceSearchEngine(extraSearchQuery)

    // SY -->
    private val throttleManager = ThrottleManager()
    // SY <--

    val items
        inline get() = state.value.items

    private var hideUnmatched = preferences.migrationHideUnmatched.get()
    private var hideWithoutUpdates = preferences.migrationHideWithoutUpdates.get()
    // KMK -->
    private var prioritizeByChapters = preferences.migrationPrioritizeByChapters.get()
    private var deepSearchMode = preferences.migrationDeepSearchMode.get()
    // KMK <--

    private val navigateBackChannel = Channel<Unit>()
    val navigateBackEvent = navigateBackChannel.receiveAsFlow()

    // KMK -->
    private val navigatedBack = AtomicBoolean(false)
    private val targetMangaLocks = Array(TARGET_MANGA_LOCK_STRIPE_COUNT) { Mutex() }

    private fun targetMangaLock(mangaId: Long): Mutex =
        targetMangaLocks[(mangaId.hashCode() and Int.MAX_VALUE) % targetMangaLocks.size]
    // KMK <--

    private var migrateJob: Job? = null

    init {
        screenModelScope.launchIO {
            val manga = mangaIds
                .map {
                    async {
                        val manga = getManga.await(it) ?: return@async null
                        val chapterInfo = getChapterInfo(it)
                        MigratingManga(
                            manga = manga,
                            chapterCount = chapterInfo.chapterCount,
                            latestChapter = chapterInfo.latestChapter,
                            source = sourceManager.getOrStub(manga.source).getNameForMangaInfo(
                                // KMK -->
                                if (manga.source == MERGED_SOURCE_ID) {
                                    sourceManager.getMergedSources(manga.id)
                                } else {
                                    null
                                },
                                // KMK <--
                            ),
                            parentContext = screenModelScope.coroutineContext,
                            // KMK -->
                        ).apply {
                            if (runManually) searchResult.value = SearchResult.NotFound
                            // KMK <--
                        }
                    }
                }
                .awaitAll()
                .filterNotNull()
            mutableState.update { it.copy(items = manga.toImmutableList()) }
            // KMK -->
            if (runManually) return@launchIO
            // KMK <--
            runMigrations(manga)
        }
    }

    private suspend fun getChapterInfo(id: Long) = getChaptersByMangaId.await(id).let { chapters ->
        ChapterInfo(
            latestChapter = chapters.maxOfOrNull { it.chapterNumber },
            chapterCount = chapters.size,
        )
    }

    // KMK -->
    // The chapter info is read once, under the same target lock as the update that wrote it,
    // instead of re-reading it here where a concurrent update could land in between
    private fun Manga.toSuccessSearchResult(chapterInfo: ChapterInfo): SearchResult.Success {
        // KMK <--
        val source = sourceManager.getOrStub(source).getNameForMangaInfo()
        return SearchResult.Success(
            manga = this,
            chapterCount = chapterInfo.chapterCount,
            latestChapter = chapterInfo.latestChapter,
            source = source,
        )
    }

    private suspend fun runMigrations(mangas: List<MigratingManga>) {
        // SY -->
        throttleManager.resetThrottle()
        // SY <--
        // KMK -->
        // val prioritizeByChapters = preferences.migrationPrioritizeByChapters.get()
        // val deepSearchMode = preferences.migrationDeepSearchMode.get()
        // KMK <--

        val sources = preferences.migrationSources.get()
            .mapNotNull { sourceManager.get(it) }

        // KMK -->
        val mangaSemaphore = Semaphore(MANGA_SEARCH_CONCURRENCY)
        val sourceSemaphore = Semaphore(SOURCE_SEARCH_CONCURRENCY)
        val perSourceSemaphores = ConcurrentHashMap<Long, Semaphore>()
        coroutineScope {
            mangas.map { manga ->
                async {
                    mangaSemaphore.withPermit {
                        if (!currentCoroutineContext().isActive) return@withPermit
                        if (manga.manga.id !in state.value.mangaIds) return@withPermit
                        if (manga.searchResult.value != SearchResult.Searching) return@withPermit
                        if (!manga.migrationScope.isActive) return@withPermit

                        val hadSearchFailure = AtomicBoolean(false)
                        val searchJob = manga.migrationScope.async {
                            if (prioritizeByChapters) {
                                sources.map { source ->
                                    async {
                                        // Wait on the busy source before taking a shared permit,
                                        // so shared permits never sit idle behind one source
                                        val perSource = perSourceSemaphores.computeIfAbsent(source.id) { Semaphore(1) }
                                        perSource.withPermit {
                                            sourceSemaphore.withPermit {
                                                when (val outcome = searchSource(manga.manga, source, deepSearchMode)) {
                                                    is SourceSearchOutcome.Found -> {
                                                        if (outcome.chapterInfo.chapterCount == 0) {
                                                            null
                                                        } else {
                                                            outcome.manga to outcome.chapterInfo
                                                        }
                                                    }
                                                    SourceSearchOutcome.Failed -> {
                                                        hadSearchFailure.set(true)
                                                        null
                                                    }
                                                    SourceSearchOutcome.NotFound -> null
                                                }
                                            }
                                        }
                                    }
                                }
                                    .mapNotNull { it.await() }
                                    .maxByOrNull { it.second.latestChapter ?: 0.0 }
                            } else {
                                sources.forEach { source ->
                                    val perSource = perSourceSemaphores.computeIfAbsent(source.id) { Semaphore(1) }
                                    val outcome = perSource.withPermit {
                                        sourceSemaphore.withPermit {
                                            searchSource(manga.manga, source, deepSearchMode)
                                        }
                                    }
                                    when (outcome) {
                                        is SourceSearchOutcome.Found ->
                                            return@async outcome.manga to outcome.chapterInfo
                                        SourceSearchOutcome.Failed -> hadSearchFailure.set(true)
                                        SourceSearchOutcome.NotFound -> Unit
                                    }
                                }
                                null
                            }
                        }
                        manga.searchingJob = searchJob

                        val result = try {
                            searchJob.await()
                        } catch (e: CancellationException) {
                            searchJob.cancel()
                            if (!currentCoroutineContext().isActive) throw e
                            return@withPermit
                        }

                        if (result != null && result.first.thumbnailUrl == null) {
                            try {
                                targetMangaLock(result.first.id).withLock {
                                    updateMangaFromRemote(
                                        result.first,
                                        fetchDetails = true,
                                        manualFetch = true,
                                    ).getOrThrow().manga
                                }
                            } catch (e: CancellationException) {
                                throw e
                                // Throwable, not Exception: getOrThrow() rethrows an Error from the extension
                                // (TODO(), a class missing from the app), which would crash the app instead of
                                // leaving the cover out
                            } catch (_: Throwable) {
                            }
                        }

                        manga.searchResult.value = result?.let { it.first.toSuccessSearchResult(it.second) }
                            ?: SearchResult.NotFound

                        if (result == null && !hadSearchFailure.get() && hideUnmatched) {
                            removeManga(manga)
                        }
                        if (result != null &&
                            hideWithoutUpdates &&
                            (result.second.latestChapter ?: 0.0) <= (manga.latestChapter ?: 0.0)
                        ) {
                            removeManga(manga)
                        }

                        updateMigrationProgress()
                    }
                }
            }.awaitAll()
        }
        // KMK <--
    }

    private suspend fun searchSource(
        manga: Manga,
        source: Source,
        deepSearchMode: Boolean,
    ): /* KMK --> */ SourceSearchOutcome /* KMK <-- */ {
        return try {
            val searchResult = if (deepSearchMode) {
                smartSearchEngine.deepSearch(source, manga.title)
            } else {
                smartSearchEngine.regularSearch(source, manga.title)
            }

            if (searchResult == null || (searchResult.url == manga.url && source.id == manga.source)) {
                // KMK -->
                return SourceSearchOutcome.NotFound
                // KMK <--
            }

            val localManga = networkToLocalManga(searchResult)
            // KMK -->
            // The chapters are read under the same per-manga lock as the update, so a
            // concurrent update of this target cannot land between its fetch and the read
            val chapterInfo = targetMangaLock(localManga.id).withLock {
                // KMK <--
                try {
                    updateMangaFromRemote(
                        manga = localManga,
                        fetchChapters = true,
                        // SY -->
                        throttleFunc = throttleManager::throttle,
                        // SY <--
                    ).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                    // Throwable, not Exception: getOrThrow() rethrows an Error from the extension
                    // (TODO(), a class missing from the app), which would crash the app instead of
                    // keeping the title without its chapters
                } catch (e: Throwable) {
                    logcat(LogPriority.ERROR, e)
                }
                getChapterInfo(localManga.id)
                // KMK -->
            }
            SourceSearchOutcome.Found(localManga, chapterInfo)
            // KMK <--
        } catch (e: CancellationException) {
            throw e
            // KMK -->
            // Throwable, not Exception: an Error from the extension's search (TODO(), a class missing from the app)
            // would crash the app. The source only counts as failed, so log the Error's stack trace.
        } catch (e: Throwable) {
            if (e is Error) {
                xLogE("Migration search failed in ${source.name} (${source.lang}, ${source.id})", e)
            }
            SourceSearchOutcome.Failed
            // KMK <--
        }
    }

    private suspend fun updateMigrationProgress() {
        mutableState.update { state ->
            state.copy(
                // KMK -->
                finishedCount = state.items.count { it.searchResult.value != SearchResult.Searching },
                migrationComplete = state.migrationComplete(),
                // KMK <--
            )
        }
        if (items.isEmpty()) {
            navigateBack()
        }
    }

    // KMK -->
    private fun State.migrationComplete() =
        // KMK <--
        items.all { it.searchResult.value != SearchResult.Searching } &&
            items.any { it.searchResult.value is SearchResult.Success }

    /** Set a manga picked from manual search to be used as migration target */
    fun useMangaForMigration(current: Long, target: Long, onMissingChapters: () -> Unit) {
        val migratingManga = items.find { it.manga.id == current } ?: return
        migratingManga.searchResult.value = SearchResult.Searching
        screenModelScope.launchIO {
            val result = migratingManga.migrationScope.async {
                val manga = getManga.await(target) ?: return@async null
                try {
                    val source = sourceManager.get(manga.source)!!
                    // KMK -->
                    // The chapters are read under the same per-manga lock as the update, so a
                    // concurrent update of this target cannot land between its fetch and the read
                    targetMangaLock(manga.id).withLock {
                        val updated = updateMangaFromRemote(
                            source = source,
                            manga = manga,
                            fetchChapters = true,
                            // SY -->
                            throttleFunc = throttleManager::throttle,
                            // SY <--
                        ).getOrThrow().manga
                        updated to getChapterInfo(updated.id)
                    }
                    // Throwable, not Exception: getOrThrow() rethrows an Error from the extension (TODO(), a class
                    // missing from the app), which would crash the app instead of showing the title as not found
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                // KMK <--
            }
                .await()

            if (result == null) {
                migratingManga.searchResult.value = SearchResult.NotFound
                withUIContext { onMissingChapters() }
                return@launchIO
            }

            migratingManga.searchResult.value = result.first.toSuccessSearchResult(result.second)
            updateMigrationProgress()
        }
    }

    fun migrateMangas() {
        migrateMangas(replace = true)
    }

    fun copyMangas() {
        migrateMangas(replace = false)
    }

    private fun migrateMangas(replace: Boolean) {
        migrateJob = screenModelScope.launchIO {
            mutableState.update { it.copy(dialog = Dialog.Progress(0f)) }
            val items = items
            try {
                items.forEachIndexed { index, manga ->
                    try {
                        ensureActive()
                        val target = manga.searchResult.value.let {
                            if (it is SearchResult.Success) {
                                it.manga
                            } else {
                                null
                            }
                        }
                        if (target != null) {
                            // KMK -->
                            // Migrating writes chapters to the target, so it takes the same
                            // per-manga lock as the search that resolved this target
                            targetMangaLock(target.id).withLock {
                                // KMK <--
                                migrateManga(
                                    current = manga.manga,
                                    target = target,
                                    replace = replace,
                                    // SY -->
                                    throttleFunc = throttleManager::throttle,
                                    // SY <--
                                )
                                // KMK -->
                            }
                            // KMK <--
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        logcat(LogPriority.WARN, throwable = e)
                    }
                    mutableState.update {
                        it.copy(dialog = Dialog.Progress((index.toFloat() / items.size).coerceAtMost(1f)))
                    }
                }

                navigateBack()
            } finally {
                mutableState.update { it.copy(dialog = null) }
                migrateJob = null
            }
        }
    }

    fun cancelMigrate() {
        migrateJob?.cancel()
        migrateJob = null
    }

    private suspend fun navigateBack() {
        // KMK -->
        if (navigatedBack.compareAndSet(false, true)) {
            navigateBackChannel.send(Unit)
        }
        // KMK <--
    }

    fun migrateNow(mangaId: Long, replace: Boolean) {
        screenModelScope.launchIO {
            val manga = items.find { it.manga.id == mangaId } ?: return@launchIO
            val target = (manga.searchResult.value as? SearchResult.Success)?.manga ?: return@launchIO
            // KMK -->
            // Same per-manga lock as migrateMangas, so "Migrate now" cannot write the target
            // while a search or a bulk migration is writing it
            targetMangaLock(target.id).withLock {
                migrateManga(current = manga.manga, target = target, replace = replace)
            }
            // KMK <--

            removeManga(mangaId)
        }
    }

    // KMK -->
    /** Cancel searching without remove it from list so user can perform manual search */
    fun cancelManga(mangaId: Long) {
        screenModelScope.launchIO {
            val item = items.find { it.manga.id == mangaId } ?: return@launchIO
            item.searchingJob?.cancel()
            item.searchingJob = null
            item.searchResult.value = SearchResult.NotFound
            updateMigrationProgress()
        }
    }
    // KMK <--

    fun removeManga(mangaId: Long) {
        screenModelScope.launchIO {
            val item = items.find { it.manga.id == mangaId } ?: return@launchIO
            removeManga(item)
            item.migrationScope.cancel()
            updateMigrationProgress()
        }
    }

    private fun removeManga(item: MigratingManga) {
        mutableState.update { it.copy(items = items.toPersistentList().remove(item)) }
    }

    override fun onDispose() {
        super.onDispose()
        items.forEach {
            it.migrationScope.cancel()
        }
    }

    fun showMigrateDialog(copy: Boolean) {
        mutableState.update { state ->
            state.copy(
                dialog = Dialog.Migrate(
                    copy = copy,
                    // KMK -->
                    totalCount = state.items.size,
                    skippedCount = state.items.count { it.searchResult.value == SearchResult.NotFound },
                    // KMK <--
                ),
            )
        }
    }

    fun showExitDialog() {
        mutableState.update {
            it.copy(dialog = Dialog.Exit)
        }
    }

    fun dismissDialog() {
        mutableState.update { it.copy(dialog = null) }
    }

    // KMK -->
    fun openOptionsDialog() {
        mutableState.update {
            it.copy(dialog = Dialog.Options)
        }
    }

    fun updateOptions() {
        hideUnmatched = preferences.migrationHideUnmatched.get()
        hideWithoutUpdates = preferences.migrationHideWithoutUpdates.get()
        prioritizeByChapters = preferences.migrationPrioritizeByChapters.get()
        deepSearchMode = preferences.migrationDeepSearchMode.get()
    }
    // KMK <--

    data class ChapterInfo(
        val latestChapter: Double?,
        val chapterCount: Int,
    )

    // KMK -->
    private sealed interface SourceSearchOutcome {
        data class Found(val manga: Manga, val chapterInfo: ChapterInfo) : SourceSearchOutcome
        data object NotFound : SourceSearchOutcome
        data object Failed : SourceSearchOutcome
    }
    // KMK <--

    sealed interface Dialog {
        data class Migrate(val copy: Boolean, val totalCount: Int, val skippedCount: Int) : Dialog
        data class Progress(@FloatRange(0.0, 1.0) val progress: Float) : Dialog
        data object Exit : Dialog

        // KMK -->
        data object Options : Dialog
        // KMK <--
    }

    data class State(
        val items: ImmutableList<MigratingManga> = persistentListOf(),
        val finishedCount: Int = 0,
        val migrationComplete: Boolean = false,
        val dialog: Dialog? = null,
    ) {
        val mangaIds: List<Long> = items.map { it.manga.id }
    }

    // KMK -->
    companion object {
        private const val TARGET_MANGA_LOCK_STRIPE_COUNT = 32

        /**
         * Titles searched in parallel. Each one fans out over the migration sources, so this
         * multiplies the request rate: keep it small so a long queue does not become a burst.
         */
        private const val MANGA_SEARCH_CONCURRENCY = 3

        /**
         * Source requests in flight across all titles. Upstream allowed 5 per title; one shared
         * budget of 8 keeps the same order of magnitude while titles progress in parallel. The
         * per-source permit still serializes each extension to a single request at a time.
         */
        private const val SOURCE_SEARCH_CONCURRENCY = 8
    }
    // KMK <--
}
