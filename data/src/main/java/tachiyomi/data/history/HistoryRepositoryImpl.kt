package tachiyomi.data.history

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import logcat.LogPriority
import tachiyomi.core.common.util.lang.toLong
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.history.model.History
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga

class HistoryRepositoryImpl(
    private val handler: DatabaseHandler,
    // KMK -->
    private val libraryPreferences: LibraryPreferences,
    // KMK <--
) : HistoryRepository {

    // KMK -->
    @OptIn(ExperimentalCoroutinesApi::class)
    // KMK <--
    override fun getHistory(
        query: String,
        // KMK -->
        unfinishedManga: Boolean?,
        unfinishedChapter: Boolean?,
        nonLibraryEntries: Boolean?,
        // KMK <--
    ): Flow<List<HistoryWithRelations>> {
        // KMK -->
        return libraryPreferences.uniqueChapterCount.changes().flatMapLatest { unique ->
            handler.subscribeToList {
                if (unique) {
                    historyViewQueries.historyUnique(
                        Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                        Manga.CHAPTER_SHOW_BOOKMARKED,
                        unfinishedManga?.toLong(),
                        unfinishedChapter?.toLong(),
                        nonLibraryEntries,
                        query,
                        HistoryMapper::mapHistoryWithRelations,
                    )
                } else {
                    historyViewQueries.history(
                        Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                        Manga.CHAPTER_SHOW_BOOKMARKED,
                        unfinishedManga?.toLong(),
                        unfinishedChapter,
                        nonLibraryEntries,
                        query,
                        HistoryMapper::mapHistoryWithRelations,
                    )
                }
            }
        }
        // KMK <--
    }

    override suspend fun getLastHistory(): HistoryWithRelations? {
        return handler.awaitOneOrNull {
            // KMK -->
            if (libraryPreferences.uniqueChapterCount.get()) {
                historyViewQueries.getLatestHistoryUnique(
                    Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                    Manga.CHAPTER_SHOW_BOOKMARKED,
                    HistoryMapper::mapHistoryWithRelations,
                )
            } else {
                historyViewQueries.getLatestHistory(
                    Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                    Manga.CHAPTER_SHOW_BOOKMARKED,
                    HistoryMapper::mapHistoryWithRelations,
                )
            }
            // KMK <--
        }
    }

    override suspend fun getTotalReadDuration(): Long {
        return handler.awaitOne { historyQueries.getReadDuration() }
    }

    override suspend fun getHistoryByMangaId(mangaId: Long): List<History> {
        return handler.awaitList { historyQueries.getHistoryByMangaId(mangaId, HistoryMapper::mapHistory) }
    }

    // KMK -->
    override suspend fun resetHistory(historyIds: List<Long>) {
        try {
            handler.await { historyQueries.resetHistoryByIds(historyIds) }
            // KMK <--
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    // KMK -->
    override suspend fun resetHistoryByMangaIds(mangaIds: List<Long>) {
        try {
            handler.await { historyQueries.resetHistoryByMangaIds(mangaIds) }
            // KMK <--
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    override suspend fun deleteAllHistory(): Boolean {
        return try {
            handler.await { historyQueries.removeAllHistory() }
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
            false
        }
    }

    override suspend fun upsertHistory(historyUpdate: HistoryUpdate) {
        try {
            handler.await {
                historyQueries.upsert(
                    historyUpdate.chapterId,
                    historyUpdate.readAt,
                    historyUpdate.sessionReadDuration,
                )
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    // SY -->
    override suspend fun upsertHistory(historyUpdates: List<HistoryUpdate>) {
        try {
            handler.await(true) {
                historyUpdates.forEach { historyUpdate ->
                    historyQueries.upsert(
                        historyUpdate.chapterId,
                        historyUpdate.readAt,
                        historyUpdate.sessionReadDuration,
                    )
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }
    // SY <--
}
