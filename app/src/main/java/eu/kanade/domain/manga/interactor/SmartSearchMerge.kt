package eu.kanade.domain.manga.interactor

import android.app.Application
import eu.kanade.domain.manga.model.copyFrom
import eu.kanade.domain.manga.model.toSManga
import exh.source.MERGED_SOURCE_ID
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.manga.interactor.DeleteByMergeId
import tachiyomi.domain.manga.interactor.DeleteMangaById
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.GetMergedReferencesById
import tachiyomi.domain.manga.interactor.InsertMergedReference
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MergedMangaReference
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.i18n.sy.SYMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class SmartSearchMerge(
    private val getManga: GetManga = Injekt.get(),
    private val getMergedReferencesById: GetMergedReferencesById = Injekt.get(),
    private val insertMergedReference: InsertMergedReference = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val deleteMangaById: DeleteMangaById = Injekt.get(),
    private val deleteByMergeId: DeleteByMergeId = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    // KMK -->
    private val databaseHandler: DatabaseHandler = Injekt.get(),
    // KMK <--
) {
    /**
     * @param originalMangaId ID of the existed merged entry or the original manga which will be used to create the new merged entry
     * @param manga The manga which will be merged into existed merged entry or the new merged entry (newly created by using [originalMangaId])
     */
    suspend fun smartSearchMerge(manga: Manga, originalMangaId: Long): Manga {
        // KMK -->
        val context = Injekt.get<Application>()
        // KMK <--
        val originalManga = getManga.await(originalMangaId)
            ?: throw IllegalArgumentException(context.stringResource(SYMR.strings.merge_unknown_entry, originalMangaId))
        if (originalManga.source == MERGED_SOURCE_ID) {
            val children = getMergedReferencesById.await(originalMangaId)
            if (children.any { it.mangaSourceId == manga.source && it.mangaUrl == manga.url }) {
                // Merged already
                return originalManga
            }

            val mangaReferences = mutableListOf(
                MergedMangaReference(
                    id = -1,
                    isInfoManga = false,
                    getChapterUpdates = true,
                    chapterSortMode = 0,
                    chapterPriority = 0,
                    downloadChapters = true,
                    mergeId = originalManga.id,
                    mergeUrl = originalManga.url,
                    mangaId = manga.id,
                    mangaUrl = manga.url,
                    mangaSourceId = manga.source,
                ),
            )

            if (children.isEmpty() || children.all { it.mangaSourceId != MERGED_SOURCE_ID }) {
                mangaReferences += MergedMangaReference(
                    id = -1,
                    isInfoManga = false,
                    getChapterUpdates = false,
                    chapterSortMode = 0,
                    chapterPriority = -1,
                    downloadChapters = false,
                    mergeId = originalManga.id,
                    mergeUrl = originalManga.url,
                    mangaId = originalManga.id,
                    mangaUrl = originalManga.url,
                    mangaSourceId = MERGED_SOURCE_ID,
                )
            }

            // todo
            insertMergedReference.awaitAll(mangaReferences)

            return originalManga
        } else {
            if (manga.id == originalMangaId) {
                // Merged already
                return originalManga
            }
            // KMK -->
            // Create the merged manga, assign its categories and insert its references atomically,
            // so a failed write cannot leave an incomplete merged entry behind.
            return databaseHandler.await(inTransaction = true) {
                // KMK <--
                var mergedManga = Manga.create()
                    .copy(
                        url = originalManga.url,
                        ogTitle = originalManga.title,
                        source = MERGED_SOURCE_ID,
                    )
                    .copyFrom(originalManga.toSManga())
                    .copy(
                        // KMK -->
                        // Keep the cover the user sees, like `ogTitle` above (toSManga() now carries the source cover)
                        ogThumbnailUrl = originalManga.thumbnailUrl,
                        // KMK <--
                        favorite = true,
                        lastUpdate = originalManga.lastUpdate,
                        viewerFlags = originalManga.viewerFlags,
                        chapterFlags = originalManga.chapterFlags,
                        dateAdded = System.currentTimeMillis(),
                    )

                var existingManga = getManga.await(mergedManga.url, mergedManga.source)
                while (existingManga != null) {
                    if (existingManga.favorite) {
                        // Duplicate entry found -> use it instead
                        mergedManga = existingManga
                        break
                    } else {
                        withNonCancellableContext {
                            existingManga?.id?.let {
                                deleteByMergeId.await(it)
                                deleteMangaById.await(it)
                            }
                        }
                    }
                    // Remove previously merged entry from database (user already removed from favorites)
                    existingManga = getManga.await(mergedManga.url, mergedManga.source)
                }

                mergedManga = networkToLocalManga(mergedManga)

                getCategories.await(originalMangaId)
                    .let { categories ->
                        mangaRepository.setMangaCategories(mergedManga.id, categories.map { it.id })
                    }

                val originalMangaReference = MergedMangaReference(
                    id = -1,
                    isInfoManga = true,
                    getChapterUpdates = true,
                    chapterSortMode = 0,
                    chapterPriority = 0,
                    downloadChapters = true,
                    mergeId = mergedManga.id,
                    mergeUrl = mergedManga.url,
                    mangaId = originalManga.id,
                    mangaUrl = originalManga.url,
                    mangaSourceId = originalManga.source,
                )

                val newMangaReference = MergedMangaReference(
                    id = -1,
                    isInfoManga = false,
                    getChapterUpdates = true,
                    chapterSortMode = 0,
                    chapterPriority = 0,
                    downloadChapters = true,
                    mergeId = mergedManga.id,
                    mergeUrl = mergedManga.url,
                    mangaId = manga.id,
                    mangaUrl = manga.url,
                    mangaSourceId = manga.source,
                )

                val mergedMangaReference = MergedMangaReference(
                    id = -1,
                    isInfoManga = false,
                    getChapterUpdates = false,
                    chapterSortMode = 0,
                    chapterPriority = -1,
                    downloadChapters = false,
                    mergeId = mergedManga.id,
                    mergeUrl = mergedManga.url,
                    mangaId = mergedManga.id,
                    mangaUrl = mergedManga.url,
                    mangaSourceId = MERGED_SOURCE_ID,
                )

                insertMergedReference.awaitAll(listOf(originalMangaReference, newMangaReference, mergedMangaReference))

                mergedManga
            }
        }

        // Note that if the manga are merged in a different order, this won't trigger, but I don't care lol
    }
}
