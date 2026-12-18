package mihon.domain.source.interactor

import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.manga.model.hasCustomCover
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.all.EHentai
import eu.kanade.tachiyomi.source.online.all.MergedSource
import logcat.LogPriority
import mihon.domain.source.models.RemoteMangaUpdate
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
import java.time.Instant

class UpdateMangaFromRemote(
    private val sourceManager: SourceManager,
    private val chapterRepository: ChapterRepository,
    private val mangaRepository: MangaRepository,
    private val syncChaptersWithSource: SyncChaptersWithSource,
    private val coverCache: CoverCache,
    private val libraryPreferences: LibraryPreferences,
    private val downloadManager: DownloadManager,
) {
    /**
     * @param manualFetch Default: `false`. If `true`, it will update cover's last modified date & fetchInterval.
     * It will also mean `downloadChapters = true` if source is [MergedSource].
     *
     * If neither [fetchDetails] nor [fetchChapters] is `true`, it will only update cover's last modified date & fetchInterval,
     * and also perform renaming downloaded folders.
     *
     * KMK -->
     * If [fetchChapters] is `false` and the manga has no chapters, chapters aren't synced: nothing is thrown, no new
     * chapters are returned, and the fetchInterval isn't updated even with [manualFetch].
     * KMK <--
     */
    suspend operator fun invoke(
        manga: Manga,
        fetchDetails: Boolean = false,
        fetchChapters: Boolean = false,
        manualFetch: Boolean = false,
        fetchWindow: Pair<Long, Long> = Pair(0, 0),
        // SY -->
        throttleFunc: suspend () -> Unit = {},
        // SY <--
    ): Result<RemoteMangaUpdate> {
        val source = sourceManager.getOrStub(manga.source)
        return invoke(
            source = source,
            manga = manga,
            fetchDetails = fetchDetails,
            fetchChapters = fetchChapters,
            manualFetch = manualFetch,
            // KMK -->
            fetchWindow = fetchWindow,
            // KMK <--
            // SY -->
            throttleFunc = throttleFunc,
            // SY <--
        )
    }

    /**
     * @param source Manually specify a source instead of getting it from `manga.source`.
     *
     * @param manualFetch Default: `false`. If `true`, it will update cover's last modified date & fetchInterval.
     * It will also mean `downloadChapters = true` if source is [MergedSource].
     *
     * If neither [fetchDetails] nor [fetchChapters] is `true`, it will only update cover's last modified date & fetchInterval,
     * and also perform renaming downloaded folders.
     *
     * KMK -->
     * If [fetchChapters] is `false` and the manga has no chapters, chapters aren't synced: nothing is thrown, no new
     * chapters are returned, and the fetchInterval isn't updated even with [manualFetch].
     * KMK <--
     */
    suspend operator fun invoke(
        source: Source,
        manga: Manga,
        fetchDetails: Boolean = false,
        fetchChapters: Boolean = false,
        manualFetch: Boolean = false,
        fetchWindow: Pair<Long, Long> = Pair(0, 0),
        // SY -->
        throttleFunc: suspend () -> Unit = {},
        // SY <--
    ): Result<RemoteMangaUpdate> {
        return try {
            val chapters = chapterRepository.getChapterByMangaId(manga.id)
                .sortedBy { it.sourceOrder }
            val update = withIOContext {
                // SY -->
                if (source is EHentai) {
                    source.getMangaUpdate(
                        manga = manga.toSManga(),
                        chapters = chapters.map(Chapter::toSChapter),
                        fetchDetails = fetchDetails,
                        fetchChapters = fetchChapters,
                        throttleFunc = throttleFunc,
                    )
                } else {
                    // SY <--
                    source.getMangaUpdate(
                        manga = manga.toSManga(),
                        chapters = chapters.map(Chapter::toSChapter),
                        fetchDetails = fetchDetails,
                        fetchChapters = fetchChapters,
                    )
                }
            }
            // KMK -->
            val updateResult = withIOContext {
                // KMK <--
                awaitUpdateFromSource(manga, update.manga, manualFetch)
                // SY -->
                val newChapters = if (source is MergedSource) {
                    source.fetchChaptersAndSync(manga, downloadChapters = manualFetch)
                    // KMK -->
                } else if (!fetchChapters && update.chapters.isEmpty()) {
                    // Chapters weren't fetched, so these are the manga's DB chapters, not the source's: none means
                    // the manga hasn't fetched any yet, not that the source has none. Syncing them would only throw
                    // NoChaptersException after the details above were saved.
                    emptyList()
                    // KMK <--
                } else {
                    // SY <--
                    syncChaptersWithSource.await(
                        rawSourceChapters = update.chapters,
                        manga = manga,
                        source = source,
                        manualFetch = manualFetch,
                        fetchWindow = fetchWindow,
                    )
                }
                val updatedManga = mangaRepository.getMangaById(manga.id)
                // KMK -->
                RemoteMangaUpdate(manga = updatedManga, newChapters = newChapters)
            }
            Result.success(updateResult)
            // Throwable, not Exception: an Error from the extension (TODO(), a class missing from the app) would escape
            // the Result and crash the callers that only read it, such as adding a title to the library from browse
        } catch (e: Throwable) {
            // KMK <--
            logcat(LogPriority.ERROR, e)
            Result.failure(e)
        }
    }

    private suspend fun awaitUpdateFromSource(
        localManga: Manga,
        remoteManga: SManga,
        manualFetch: Boolean,
    ): Boolean {
        val title = resolveTitle(localManga, remoteManga)
        val coverLastModified = resolveCoverLastModified(localManga, remoteManga, manualFetch)

        val success = mangaRepository.update(
            buildMangaUpdate(localManga, remoteManga, title, coverLastModified),
        )
        if (success && title != null) {
            downloadManager.renameManga(localManga, title)
        }
        return success
    }

    private fun resolveTitle(localManga: Manga, remoteManga: SManga): String? {
        val remoteTitle = try {
            remoteManga.title
        } catch (_: UninitializedPropertyAccessException) {
            ""
        }

        // if the manga isn't a favorite (or 'update titles' preference is enabled), set its title from source and update in db
        return if (remoteTitle.isNotEmpty() && (!localManga.favorite || libraryPreferences.updateMangaTitles.get())) {
            remoteTitle
        } else {
            null
        }
    }

    private fun resolveCoverLastModified(
        localManga: Manga,
        remoteManga: SManga,
        manualFetch: Boolean,
    ): Long? {
        return when {
            // Never refresh covers if the url is empty to avoid "losing" existing covers
            remoteManga.thumbnail_url.isNullOrEmpty() -> null
            // KMK -->
            // Compare source URL with source URL: `thumbnailUrl` would be the user's custom cover URL
            // when one is set, so the cover cache would be wiped on every update.
            !manualFetch && localManga.ogThumbnailUrl == remoteManga.thumbnail_url -> null
            // KMK <--
            localManga.isLocal() -> Instant.now().toEpochMilli()
            localManga.hasCustomCover(coverCache) -> {
                coverCache.deleteFromCache(localManga, false)
                null
            }
            else -> {
                coverCache.deleteFromCache(localManga, false)
                Instant.now().toEpochMilli()
            }
        }
    }

    private fun buildMangaUpdate(
        localManga: Manga,
        remoteManga: SManga,
        title: String?,
        coverLastModified: Long?,
    ): MangaUpdate {
        val thumbnailUrl = remoteManga.thumbnail_url?.takeIf { it.isNotEmpty() }
        val isLocal = localManga.isLocal()
        return MangaUpdate(
            id = localManga.id,
            title = title,
            coverLastModified = coverLastModified,
            // KMK -->
            // For local source, metadata comes from ComicInfo.xml, so absent fields clear the stored values.
            // The update query coalesces nulls, so empty values are needed to clear them.
            author = if (isLocal) remoteManga.author.orEmpty() else remoteManga.author,
            artist = if (isLocal) remoteManga.artist.orEmpty() else remoteManga.artist,
            description = if (isLocal) remoteManga.description.orEmpty() else remoteManga.description,
            genre = if (isLocal) remoteManga.getGenres().orEmpty() else remoteManga.getGenres(),
            // KMK <--
            thumbnailUrl = thumbnailUrl,
            status = remoteManga.status.toLong(),
            updateStrategy = remoteManga.update_strategy,
            initialized = true,
            memo = remoteManga.memo,
        )
    }
}
