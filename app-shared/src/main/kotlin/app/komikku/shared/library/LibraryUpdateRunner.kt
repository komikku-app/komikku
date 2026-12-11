package app.komikku.shared.library

import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import exh.source.LIBRARY_UPDATE_EXCLUDED_SOURCES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import tachiyomi.domain.library.model.GroupLibraryMode
import tachiyomi.domain.library.model.LibraryGroup
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga

/**
 * KMK: refreshes library entries from their sources. Platform-neutral interface so the desktop app
 * (coroutine runner below) and, later, Android (its WorkManager `LibraryUpdateJob`) can sit behind it.
 */
interface LibraryUpdateRunner {

    sealed interface Target {
        data class Single(val mangaId: Long) : Target
        data class Category(val categoryId: Long) : Target

        /**
         * These library entries (Android's `LibraryUpdateJob.startNow(mangaIds = …)`: an explicit library selection).
         * Like Android, of the update restrictions only "fetch once" (an entry with chapters and `ONLY_FETCH_ONCE`)
         * applies.
         */
        data class Entries(val mangaIds: Set<Long>) : Target

        /**
         * A page of a library grouped by something other than category ([groupType], a `LibraryGroup` constant;
         * [mangaIds] are the page's entries): Android SY's grouped update (`LibraryUpdateJob.addMangaToQueue`, group
         * branch). `LibraryPreferences.groupLibraryUpdateType` decides between the whole library (as [All]: `GLOBAL`,
         * or `ALL_BUT_UNGROUPED` on the ungrouped page) and the page's entries; all update restrictions and the
         * update order apply, like a category update.
         */
        data class Group(val groupType: Int, val mangaIds: Set<Long>) : Target
        data object All : Target
    }

    /** `null` when nothing ran yet. */
    val progress: StateFlow<LibraryUpdateProgress?>

    /** Starts an update; returns `false` if one is already running. */
    fun start(target: Target): Boolean

    fun cancel()
}

data class LibraryUpdateProgress(
    val target: LibraryUpdateRunner.Target,
    val total: Int,
    val done: Int = 0,
    val current: List<String> = emptyList(),
    val newChapters: Int = 0,
    /** The entries that got new chapters, with how many (P17: Android's "New chapters found" notification lists them). */
    val updated: List<Pair<Manga, Int>> = emptyList(),
    val failed: List<Pair<Manga, String>> = emptyList(),
    val skipped: Int = 0,
    /**
     * Of [skipped]: explicitly selected entries ([LibraryUpdateRunner.Target.Entries]) of SY's
     * `LIBRARY_UPDATE_EXCLUDED_SOURCES`, which are never updated.
     */
    val excluded: Int = 0,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    /**
     * Which update this is (P17 review fix): every [LibraryUpdateRunner.start] gets a new one, so two runs never have
     * equal progress values — a state flow conflates equal values, and a fast second run's finished progress could
     * otherwise equal the first one's and never reach a collector (the notifications).
     */
    val runId: Long = 0,
)

/**
 * KMK: which library entries an update refreshes, from Android's `LibraryUpdateJob.addMangaToQueue`:
 * a category's entries, for "all" the included / excluded update categories, a group page by
 * `groupLibraryUpdateType`; without SY's `LIBRARY_UPDATE_EXCLUDED_SOURCES` (all but a single entry's refresh; explicitly
 * selected ones are reported in [Result.excluded]); then the
 * "smart update" restrictions and "only fetch once" strategy, in the job's order (due today, started, recently read,
 * title).
 */
object LibraryUpdateSelection {

    /**
     * [excluded]: entries of a [LibraryUpdateRunner.Target.Entries] selection whose source is excluded from updates (not
     * in [skipped]); for the other targets such entries are dropped silently, like Android SY.
     */
    data class Result(
        val toUpdate: List<LibraryManga>,
        val skipped: List<LibraryManga>,
        val excluded: List<LibraryManga> = emptyList(),
    )

    /**
     * [excludedSources]: SY's `LIBRARY_UPDATE_EXCLUDED_SOURCES`, which holds the delegated NHentai ids only once the
     * source manager published them; the runner reads it after its `awaitReady`.
     */
    fun select(
        library: List<LibraryManga>,
        target: LibraryUpdateRunner.Target,
        preferences: LibraryPreferences,
        fetchWindowUpperBound: Long,
        excludedSources: Collection<Long> = LIBRARY_UPDATE_EXCLUDED_SOURCES,
    ): Result {
        val excludedIds = excludedSources.toSet()
        val candidates = when (target) {
            is LibraryUpdateRunner.Target.Single -> return Result(library.filter { it.manga.id == target.mangaId }.take(1), emptyList())
            is LibraryUpdateRunner.Target.Category -> library.filter { target.categoryId in it.categories }
            // Android's targeted update: only the "fetch once" restriction applies
            is LibraryUpdateRunner.Target.Entries -> {
                val (excluded, selected) = library
                    .filter { it.manga.id in target.mangaIds }
                    .distinctBy { it.manga.id }
                    .partition { it.manga.source in excludedIds }
                return Result(
                    toUpdate = selected.filterNot { it.manga.updateStrategy == UpdateStrategy.ONLY_FETCH_ONCE && it.totalChapters > 0L },
                    skipped = emptyList(),
                    excluded = excluded,
                )
            }
            is LibraryUpdateRunner.Target.Group -> {
                val mode = preferences.groupLibraryUpdateType.get()
                if (
                    target.groupType == LibraryGroup.BY_DEFAULT ||
                    mode == GroupLibraryMode.GLOBAL ||
                    (mode == GroupLibraryMode.ALL_BUT_UNGROUPED && target.groupType == LibraryGroup.UNGROUPED)
                ) {
                    library.inUpdateCategories(preferences)
                } else {
                    library.filter { it.manga.id in target.mangaIds }
                }
            }
            LibraryUpdateRunner.Target.All -> library.inUpdateCategories(preferences)
        }.distinctBy { it.manga.id }
            // Android SY's `LibraryUpdateJob.updateChapterList`: galleries of these sources (E-Hentai, Pururin, the
            // NHentai delegates) are never updated, and not counted as skipped
            .filterNot { it.manga.source in excludedIds }

        val restrictions = preferences.autoUpdateMangaRestrictions.get()
        val (toUpdate, skipped) = candidates.partition {
            when {
                it.manga.updateStrategy == UpdateStrategy.ONLY_FETCH_ONCE && it.totalChapters > 0L -> false
                LibraryPreferences.MANGA_NON_COMPLETED in restrictions && it.manga.status.toInt() == SManga.COMPLETED -> false
                LibraryPreferences.MANGA_HAS_UNREAD in restrictions && it.unreadCount != 0L -> false
                LibraryPreferences.MANGA_NON_READ in restrictions && it.totalChapters > 0L && !it.hasStarted -> false
                LibraryPreferences.MANGA_OUTSIDE_RELEASE_PERIOD in restrictions && it.manga.nextUpdate > fetchWindowUpperBound -> false
                else -> true
            }
        }
        return Result(
            toUpdate = toUpdate.sortedWith(
                compareByDescending<LibraryManga> { it.manga.nextUpdate <= fetchWindowUpperBound }
                    .thenByDescending { it.lastRead > 0L }
                    .thenByDescending { it.lastRead }
                    .thenByDescending { it.manga.title },
            ),
            skipped = skipped,
        )
    }

    /** "All": the entries of the included update categories (all when none) that are in no excluded one. */
    private fun List<LibraryManga>.inUpdateCategories(preferences: LibraryPreferences): List<LibraryManga> {
        val included = preferences.updateCategories.get().map { it.toLong() }.toSet()
        val excluded = preferences.updateCategoriesExclude.get().map { it.toLong() }.toSet()
        return filter {
            (included.isEmpty() || it.categories.intersect(included).isNotEmpty()) &&
                it.categories.intersect(excluded).isEmpty()
        }
    }
}

/**
 * KMK: [LibraryUpdateRunner] as a coroutine job in [scope] (desktop; Android keeps WorkManager): selects
 * entries with [LibraryUpdateSelection], refreshes up to [parallelism] at a time through [updateManga]
 * (returns the number of new chapters; the desktop passes `UpdateMangaFromRemote`), reports progress
 * and per-entry errors (also handed to [onError], e.g. to store them like Android's update errors).
 */
class CoroutineLibraryUpdateRunner(
    private val scope: CoroutineScope,
    private val getLibrary: suspend () -> List<LibraryManga>,
    private val preferences: LibraryPreferences,
    private val fetchWindowUpperBound: () -> Long,
    private val updateManga: suspend (Manga) -> Int,
    private val onError: suspend (Manga, Throwable) -> Unit = { _, _ -> },
    private val onFinished: suspend (LibraryUpdateProgress) -> Unit = {},
    private val parallelism: Int = 3,
    /**
     * Called when an update starts, before its progress is published (e.g. to store the "last updated" time). When it
     * throws, [start] throws and nothing is published or started.
     */
    private val onStarted: (LibraryUpdateRunner.Target) -> Unit = {},
    /**
     * Suspends until the entries can be refreshed, before selecting them (the desktop: until the source manager loaded
     * the extension and JavaScript sources, so an update at launch does not resolve them to stubs). The progress is
     * published (total 0) while it waits; cancelling the update ends the wait.
     */
    private val awaitReady: suspend () -> Unit = {},
    /** SY's excluded sources, read after [awaitReady] for every target (the desktop publishes them with the sources). */
    private val excludedSources: () -> Collection<Long> = { LIBRARY_UPDATE_EXCLUDED_SOURCES },
) : LibraryUpdateRunner {

    private val _progress = MutableStateFlow<LibraryUpdateProgress?>(null)
    override val progress: StateFlow<LibraryUpdateProgress?> = _progress.asStateFlow()

    private var job: Job? = null

    private var lastRunId = 0L

    @Synchronized
    override fun start(target: LibraryUpdateRunner.Target): Boolean {
        if (job?.isActive == true) return false
        onStarted(target)
        _progress.value = LibraryUpdateProgress(target = target, total = 0, runId = ++lastRunId)
        job = scope.launch {
            try {
                awaitReady()
                val selection = LibraryUpdateSelection.select(getLibrary(), target, preferences, fetchWindowUpperBound(), excludedSources())
                _progress.update {
                    it?.copy(
                        total = selection.toUpdate.size,
                        skipped = selection.skipped.size + selection.excluded.size,
                        excluded = selection.excluded.size,
                    )
                }
                val semaphore = Semaphore(parallelism)
                coroutineScope {
                    selection.toUpdate.forEach { item ->
                        launch {
                            semaphore.withPermit { updateOne(item.manga) }
                        }
                    }
                }
                _progress.update { it?.copy(finished = true, current = emptyList()) }
            } catch (e: CancellationException) {
                _progress.update { it?.copy(finished = true, cancelled = true, current = emptyList()) }
                throw e
            } finally {
                withContext(NonCancellable) { _progress.value?.let { onFinished(it) } }
            }
        }
        // Cancelled before its body started (an immediate cancel): the body's handler never ran, end the progress here
        // so whoever waits for it is released. A later update has its own progress object.
        val started = _progress.value
        job?.invokeOnCompletion { cause ->
            if (cause != null) {
                _progress.compareAndSet(started, started?.copy(finished = true, cancelled = true))
            }
        }
        return true
    }

    private suspend fun updateOne(manga: Manga) {
        _progress.update { it?.copy(current = it.current + manga.title) }
        try {
            val added = updateManga(manga)
            _progress.update {
                it?.copy(newChapters = it.newChapters + added, updated = if (added > 0) it.updated + (manga to added) else it.updated)
            }
        } catch (e: Throwable) {
            // Only the update's own cancellation ends it: a CancellationException the extension throws itself (its own
            // timeout), which UpdateMangaFromRemote returns as the failure, is this entry's failure instead of silently
            // ending the entry without one (#2068, the desktop sibling of ISSUES.md's entry for LibraryUpdateJob)
            currentCoroutineContext().ensureActive()
            _progress.update { it?.copy(failed = it.failed + (manga to (e.message ?: e::class.simpleName.orEmpty()))) }
            onError(manga, e)
        } finally {
            _progress.update { it?.copy(done = it.done + 1, current = it.current - manga.title) }
        }
    }

    override fun cancel() {
        job?.cancel()
    }
}
