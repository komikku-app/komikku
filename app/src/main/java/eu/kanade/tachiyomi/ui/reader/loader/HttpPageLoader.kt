package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import exh.source.isEhBasedSource
import exh.util.DataSaver
import exh.util.DataSaver.Companion.getImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.math.min

/**
 * Loader used to load chapters from an online source.
 */
@OptIn(DelicateCoroutinesApi::class)
internal class HttpPageLoader(
    private val chapter: ReaderChapter,
    private val source: HttpSource,
    private val chapterCache: ChapterCache = Injekt.get(),
    // SY -->
    private val readerPreferences: ReaderPreferences = Injekt.get(),
    sourcePreferences: SourcePreferences = Injekt.get(),
    // SY <--
) : PageLoader() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * A queue used to manage requests one by one while allowing priorities.
     */
    private val queue = PriorityBlockingQueue<PriorityPage>()

    private val preloadSize = /* SY --> */ readerPreferences.preloadSize.get() // SY <--

    // SY -->
    private val dataSaver = DataSaver(source, sourcePreferences)
    // SY <--

    // KMK -->
    /**
     * The reader threads setting, at least 1: the setting offers 0, which would start no queue worker, so no page
     * would ever load.
     */
    private val readerThreads = readerPreferences.readerThreads.get().coerceAtLeast(1)

    /**
     * One lock per page index, so a page is never loaded twice at once. Two loads of one page would write the same
     * cache entry, and the one that can't get the entry's editor marks the page ready on the old image.
     */
    private val pageLocks = ConcurrentHashMap<Int, Mutex>()

    /**
     * Caps the loads running at once at the reader threads setting, retries loaded outside the queue included.
     */
    private val loadPermits = Semaphore(readerThreads)

    /**
     * Loads running now, so a page the reader opens can cancel in-flight preloads and get a worker
     * promptly instead of waiting behind them.
     */
    private val activeLoads = mutableListOf<ActiveLoad>()
    // KMK <--

    init {
        // EXH -->
        repeat(/* KMK --> */ readerThreads /* KMK <-- */) {
            // EXH <--
            scope.launchIO {
                flow {
                    while (true) {
                        emit(runInterruptible { queue.take() })
                    }
                }
                    .filter {
                        it.page.status == Page.State.Queue /* KMK --> */ || it.priority == PriorityPage.RETRY // KMK <--
                    }
                    .collect { priorityPage ->
                        // KMK -->
                        coroutineScope {
                            val active = ActiveLoad(priorityPage)
                            val job = launch(start = CoroutineStart.LAZY) {
                                loadPageExclusively(
                                    page = priorityPage.page,
                                    force = priorityPage.priority == PriorityPage.RETRY,
                                    // A retry marks its page as loading, so that every other entry for the page skips it
                                    onlyIfQueued = priorityPage.priority != PriorityPage.RETRY,
                                )
                            }
                            active.job = job
                            synchronized(activeLoads) {
                                activeLoads += active
                                // A higher-priority page started waiting after this entry was taken.
                                val queued = queue.peek()
                                if (priorityPage.priority < PriorityPage.CURRENT &&
                                    queued != null &&
                                    queued.priority > priorityPage.priority
                                ) {
                                    active.preempted = true
                                    active.job?.cancel()
                                }
                            }
                            job.start()
                            try {
                                job.join()
                            } finally {
                                val preempted = synchronized(activeLoads) {
                                    activeLoads.remove(active)
                                    active.preempted
                                }
                                if (preempted && scope.isActive) {
                                    val page = priorityPage.page
                                    val status = page.status
                                    // Requeue a preload that was cancelled before it finished, but keep a real
                                    // failure as an error so the user sees it.
                                    if (status != Page.State.Ready && status !is Page.State.Error) {
                                        page.status = Page.State.Queue
                                        queue.offer(priorityPage)
                                    }
                                }
                            }
                        }
                        // KMK <--
                    }
            }
            // EXH -->
        }
        // EXH <--
    }

    override var isLocal: Boolean = false

    /**
     * Returns the page list for a chapter. It tries to return the page list from the local cache,
     * otherwise fallbacks to network.
     */
    override suspend fun getPages(): List<ReaderPage> {
        val pages = try {
            chapterCache.getPageListFromCache(chapter.chapter.toDomainChapter()!!)
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            source.getPageList(chapter.chapter)
        }
        // SY -->
        val rp = pages.mapIndexed { index, page ->
            // Don't trust sources and use our own indexing
            ReaderPage(index, page.url, page.imageUrl)
        }
        if (readerPreferences.aggressivePageLoading.get()) {
            rp.forEach {
                if (it.status == Page.State.Queue) {
                    queue.offer(PriorityPage(it, 0))
                }
            }
        }
        return rp
        // SY <--
    }

    /**
     * Loads a page through the queue. Handles re-enqueueing pages if they were evicted from the cache.
     */
    override suspend fun loadPage(page: ReaderPage) = withIOContext {
        val imageUrl = page.imageUrl

        // Check if the image has been deleted
        if (page.status == Page.State.Ready && imageUrl != null && !chapterCache.isImageInCache(imageUrl)) {
            page.status = Page.State.Queue
        }

        // Automatically retry failed pages when subscribed to this page
        if (page.status is Page.State.Error) {
            page.status = Page.State.Queue
        }

        val queuedPages = mutableListOf<PriorityPage>()
        if (page.status == Page.State.Queue) {
            // KMK -->
            // The page the reader is on outranks the pages preloaded after it, so the image being
            // read never loads behind the next ones.
            queuedPages += PriorityPage(page, PriorityPage.CURRENT).also { queue.offer(it) }
            cancelInFlightPreloads()
            // KMK <--
        }
        queuedPages += preloadNextPages(page, preloadSize)

        suspendCancellableCoroutine<Nothing> { continuation ->
            continuation.invokeOnCancellation {
                queuedPages.forEach {
                    if (it.page.status == Page.State.Queue) {
                        queue.remove(it)
                    }
                }
            }
        }
    }

    /**
     * Retries a page. This method is only called from user interaction on the viewer.
     */
    override fun retryPage(page: ReaderPage) {
        // KMK -->
        markRetrying(page)
        // KMK <--
        if (page.status is Page.State.Error) {
            page.status = Page.State.Queue
        }
        // EXH -->
        // Grab a new image URL on EXH sources
        if (source.isEhBasedSource()) {
            page.imageUrl = null
        }

        if (readerPreferences.readerInstantRetry.get()) {
            // KMK -->
            // Load it in the next free slot, ahead of the queue, and skip the cached image
            scope.launchIO { loadPageExclusively(page, force = true, onlyIfQueued = false) }
            // KMK <--
        } else {
            // EXH <--
            queue.offer(PriorityPage(page, PriorityPage.RETRY))
        }
    }

    override fun recycle() {
        super.recycle()
        scope.cancel()
        queue.clear()

        // Cache current page list progress for online chapters to allow a faster reopen
        chapter.pages?.let { pages ->
            launchIO {
                try {
                    // Convert to pages without reader information
                    val pagesToSave = pages.map { Page(it.index, it.url, it.imageUrl) }
                    chapterCache.putPageListToCache(chapter.chapter.toDomainChapter()!!, pagesToSave)
                } catch (e: Throwable) {
                    if (e is CancellationException) {
                        throw e
                    }
                }
            }
        }
    }

    /**
     * Preloads the given [amount] of pages after the [currentPage] with a lower priority.
     *
     * @return a list of [PriorityPage] that were added to the [queue]
     */
    private fun preloadNextPages(currentPage: ReaderPage, amount: Int): List<PriorityPage> {
        val pageIndex = currentPage.index
        val pages = currentPage.chapter.pages ?: return emptyList()
        if (pageIndex == pages.lastIndex) return emptyList()

        return pages
            .subList(pageIndex + 1, min(pageIndex + 1 + amount, pages.size))
            .mapNotNull {
                if (it.status == Page.State.Queue) {
                    PriorityPage(it, PriorityPage.ADJACENT).apply { queue.offer(this) }
                } else {
                    null
                }
            }
    }

    // KMK -->
    /**
     * Shows [page] as loading until its retry runs, straight from whatever it was: Ready for an image that failed to
     * decode, Error for a failed download, or Queue for a page still waiting in the queue. The viewer then drops its
     * Retry button instead of offering another download, and the queue skips every other entry left for the page,
     * which would load it without skipping the cached image or download it twice. Never going through Queue leaves no
     * moment for such an entry to slip in. A page already loading keeps its status.
     */
    private fun markRetrying(page: ReaderPage) {
        if (page.status != Page.State.LoadPage && page.status != Page.State.DownloadImage) {
            page.status = Page.State.LoadPage
        }
    }

    /**
     * Cancels loads of preloaded pages still in flight, so the current page can take a worker as soon as one stops.
     * Their entries are put back in the queue by the workers that were running them.
     */
    private fun cancelInFlightPreloads() {
        synchronized(activeLoads) {
            activeLoads.forEach { active ->
                if (active.priorityPage.priority < PriorityPage.CURRENT &&
                    active.job?.cancel() == true
                ) {
                    active.preempted = true
                }
            }
        }
    }

    /**
     * Loads the page once no other load of it is running and a load slot is free. The page lock is taken first, so
     * a load holding a slot never waits for anything else.
     *
     * @param onlyIfQueued skip the page unless it is still queued once the lock is taken: a queue entry for a page
     * another load has finished since is stale.
     */
    private suspend fun loadPageExclusively(page: ReaderPage, force: Boolean, onlyIfQueued: Boolean) {
        pageLocks.computeIfAbsent(page.index) { Mutex() }.withLock {
            if (!onlyIfQueued || page.status == Page.State.Queue) {
                loadPermits.withPermit { internalLoadPage(page, force) }
            }
        }
    }
    // KMK <--

    /**
     * Loads the page, retrieving the image URL and downloading the image if necessary.
     * Downloaded images are stored in the chapter cache.
     *
     * @param page the page whose source image has to be downloaded.
     */
    private suspend fun internalLoadPage(page: ReaderPage, force: Boolean) {
        try {
            if (page.imageUrl.isNullOrEmpty()) {
                page.status = Page.State.LoadPage
                page.imageUrl = source.getImageUrl(page)
            }
            val imageUrl = page.imageUrl!!

            if (force || !chapterCache.isImageInCache(imageUrl)) {
                page.status = Page.State.DownloadImage
                val imageResponse = source.getImage(page, dataSaver)
                chapterCache.putImageToCache(imageUrl, imageResponse)
            }

            page.stream = { chapterCache.getImageFile(imageUrl).inputStream() }
            page.status = Page.State.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            page.status = Page.State.Error(e)
        }
    }

    // EXH -->
    fun boostPage(page: ReaderPage) {
        if (page.status == Page.State.Queue) {
            scope.launchIO {
                loadPage(page)
            }
        }
    }
    // EXH <--
}

/**
 * A load a queue worker is running, tracked so it can be preempted by the page the reader opens.
 */
private class ActiveLoad(
    val priorityPage: PriorityPage,
) {
    var job: Job? = null
    var preempted: Boolean = false
}

/**
 * Data class used to keep ordering of pages in order to maintain priority.
 */
@OptIn(ExperimentalAtomicApi::class)
private class PriorityPage(
    val page: ReaderPage,
    val priority: Int,
) : Comparable<PriorityPage> {
    companion object {
        private val idGenerator = AtomicInt(0)

        // KMK -->
        /**
         * Priority of the page the reader is currently on. It is picked before the pages preloaded
         * after it, so the image being read is never loaded behind the next ones.
         */
        const val RETRY = 3
        const val CURRENT = 2
        const val DEFAULT = 1
        const val ADJACENT = 0
        // KMK <--
    }

    private val identifier = idGenerator.incrementAndFetch()

    override fun compareTo(other: PriorityPage): Int {
        val p = other.priority.compareTo(priority)
        return if (p != 0) p else identifier.compareTo(other.identifier)
    }
}
