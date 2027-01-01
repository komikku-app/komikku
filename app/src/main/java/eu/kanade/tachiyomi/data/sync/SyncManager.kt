package eu.kanade.tachiyomi.data.sync

import android.content.Context
import android.net.Uri
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.sync.models.SyncSettings
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreJob
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.backup.restore.restorers.MangaRestorer
import eu.kanade.tachiyomi.data.sync.service.GoogleDriveSyncService
import eu.kanade.tachiyomi.data.sync.service.SyncData
import eu.kanade.tachiyomi.data.sync.service.SyncYomiSyncService
import eu.kanade.tachiyomi.data.sync.service.WebDavSyncService
import exh.source.MERGED_SOURCE_ID
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import logcat.logcat
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Chapters
import tachiyomi.data.DatabaseHandler
import tachiyomi.data.manga.MangaMapper.mapManga
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.util.Date
import kotlin.system.measureTimeMillis

/**
 * A manager to handle synchronization tasks in the app, such as updating
 * sync preferences and performing synchronization with a remote server.
 *
 * @property context The application context.
 */
class SyncManager(
    private val context: Context,
    private val handler: DatabaseHandler = Injekt.get(),
    private val syncPreferences: SyncPreferences = Injekt.get(),
    private var json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    },
    private val getCategories: GetCategories = Injekt.get(),
) {
    private val backupCreator: BackupCreator = BackupCreator(context, false)
    private val notifier: SyncNotifier = SyncNotifier(context)
    private val mangaRestorer: MangaRestorer = MangaRestorer()

    enum class SyncService(val value: Int) {
        NONE(0),
        SYNCYOMI(1),
        GOOGLE_DRIVE(2),
        // KMK -->
        WEB_DAV(3),
        // KMK <--
        ;

        companion object {
            fun fromInt(value: Int) = entries.firstOrNull { it.value == value } ?: NONE
        }
    }

    /**
     * Syncs data with a sync service.
     *
     * This function retrieves local data (favorites, manga, extensions, and categories)
     * from the database using the BackupManager, then synchronizes the data with a sync service.
     */
    suspend fun syncData() {
        // Reset isSyncing in case it was left over or failed syncing during restore.
        handler.await(inTransaction = true) {
            mangasQueries.resetIsSyncing()
            chaptersQueries.resetIsSyncing()
        }

        val syncOptions = syncPreferences.getSyncSettings()
        val databaseManga = getAllMangaThatNeedsSync()

        val backupOptions = BackupOptions(
            libraryEntries = syncOptions.libraryEntries,
            categories = syncOptions.categories,
            chapters = syncOptions.chapters,
            tracking = syncOptions.tracking,
            history = syncOptions.history,
            extensionStores = syncOptions.extensionStores,
            appSettings = syncOptions.appSettings,
            sourceSettings = syncOptions.sourceSettings,
            privateSettings = syncOptions.privateSettings,

            // SY -->
            customInfo = syncOptions.customInfo,
            readEntries = syncOptions.readEntries,
            savedSearchesFeeds = syncOptions.savedSearchesFeeds,
            // SY <--
        )

        logcat(LogPriority.DEBUG) { "Begin create backup" }
        val backupManga = backupCreator.backupMangas(databaseManga, backupOptions)
        val backup = Backup(
            backupManga = backupManga,
            backupCategories = backupCreator.backupCategories(backupOptions),
            backupSources = backupCreator.backupSources(backupManga),
            backupPreferences = backupCreator.backupAppPreferences(backupOptions),
            backupSourcePreferences = backupCreator.backupSourcePreferences(backupOptions),
            backupExtensionStores = backupCreator.backupExtensionStores(backupOptions),

            // SY -->
            backupSavedSearches = backupCreator.backupSavedSearches(backupOptions),
            // SY <--

            // KMK -->
            backupFeeds = backupCreator.backupFeeds(backupOptions),
            // KMK <--
        )
        logcat(LogPriority.DEBUG) { "End create backup" }

        // Create the SyncData object
        val syncData = SyncData(
            deviceId = syncPreferences.uniqueDeviceID(),
            backup = backup,
        )

        // Handle sync based on the selected service
        val syncService = when (val syncService = SyncService.fromInt(syncPreferences.syncService.get())) {
            SyncService.SYNCYOMI -> {
                SyncYomiSyncService(
                    context,
                    json,
                    syncPreferences,
                    notifier,
                )
            }

            SyncService.GOOGLE_DRIVE -> {
                GoogleDriveSyncService(context, json, syncPreferences)
            }

            // KMK -->
            SyncService.WEB_DAV -> {
                WebDavSyncService(context, json, syncPreferences, notifier)
            }
            // KMK <--

            else -> {
                logcat(LogPriority.ERROR) { "Invalid sync service type: $syncService" }
                null
            }
        }

        val remoteBackup = syncService?.doSync(syncData)

        if (remoteBackup == null) {
            logcat(LogPriority.DEBUG) { "Skip restore due to network issues" }
            // should we call showSyncError?
            return
        }

        if (remoteBackup === syncData.backup) {
            // nothing changed
            logcat(LogPriority.DEBUG) { "Skip restore due to remote was overwrite from local" }
            syncPreferences.lastSyncTimestamp.set(Date().time)
            notifier.showSyncSuccess("Sync completed successfully")
            return
        }

        // Stop the sync early if the remote backup is null or empty
        if (remoteBackup.backupManga.isEmpty()) {
            notifier.showSyncError("No data found on remote server.")
            return
        }

        // Check if it's first sync based on lastSyncTimestamp
        if (syncPreferences.lastSyncTimestamp.get() == 0L && databaseManga.isNotEmpty()) {
            // It's first sync no need to restore data. (just update remote data)
            syncPreferences.lastSyncTimestamp.set(Date().time)
            notifier.showSyncSuccess("Updated remote data successfully")
            return
        }

        val (filteredFavorites, nonFavorites) = filterFavoritesAndNonFavorites(remoteBackup)
        // KMK -->
        // Removals from the library are library entries too, which this device may not sync
        if (syncOptions.libraryEntries) {
            updateNonFavorites(nonFavorites)
        }
        // KMK <--

        val newSyncData = backup.copy(
            // KMK -->
            backupManga = filteredFavorites.onEach { it.dropPartsNotSynced(syncOptions) },
            // KMK <--
            backupCategories = remoteBackup.backupCategories,
            backupSources = remoteBackup.backupSources,
            // KMK -->
            // The remote device may sync private settings even when this one doesn't
            backupPreferences = remoteBackup.backupPreferences.withoutPrivate(syncOptions),
            backupSourcePreferences = remoteBackup.backupSourcePreferences.map {
                it.copy(prefs = it.prefs.withoutPrivate(syncOptions))
            },
            // KMK <--
            backupExtensionStores = remoteBackup.backupExtensionStores,

            // SY -->
            backupSavedSearches = remoteBackup.backupSavedSearches,
            // SY <--

            // KMK -->
            backupFeeds = remoteBackup.backupFeeds,
            // KMK <--
        )

        // It's local sync no need to restore data. (just update remote data)
        if (filteredFavorites.isEmpty()) {
            // update the sync timestamp
            syncPreferences.lastSyncTimestamp.set(Date().time)
            notifier.showSyncSuccess("Sync completed successfully")
            return
        }

        val backupUri = writeSyncDataToCache(context, newSyncData)
        logcat(LogPriority.DEBUG) { "Got Backup Uri: $backupUri" }
        if (backupUri != null) {
            BackupRestoreJob.start(
                context,
                backupUri,
                sync = true,
                options = RestoreOptions(
                    // KMK -->
                    libraryEntries = syncOptions.libraryEntries,
                    categories = syncOptions.categories,
                    appSettings = syncOptions.appSettings,
                    extensionStores = syncOptions.extensionStores,
                    sourceSettings = syncOptions.sourceSettings,
                    savedSearchesFeeds = syncOptions.savedSearchesFeeds,
                    // KMK <--
                ),
            )

            // update the sync timestamp
            syncPreferences.lastSyncTimestamp.set(Date().time)
        } else {
            logcat(LogPriority.ERROR) { "Failed to write sync data to file" }
        }
    }

    // KMK -->
    private fun List<BackupPreference>.withoutPrivate(syncOptions: SyncSettings): List<BackupPreference> {
        return if (syncOptions.privateSettings) this else filterNot { Preference.isPrivate(it.key) }
    }

    /**
     * Drops the parts of a remote entry that this device doesn't sync, so restoring it
     * doesn't overwrite them with the remote device's copy.
     */
    private fun BackupManga.dropPartsNotSynced(syncOptions: SyncSettings) {
        if (!syncOptions.chapters) chapters = emptyList()
        if (!syncOptions.tracking) tracking = emptyList()
        if (!syncOptions.history) history = emptyList()
        if (!syncOptions.customInfo) {
            customTitle = null
            customArtist = null
            customAuthor = null
            customDescription = null
            customGenre = null
            customStatus = 0
            customThumbnailUrl = null
        }
    }
    // KMK <--

    private fun writeSyncDataToCache(context: Context, backup: Backup): Uri? {
        val cacheFile = File(context.cacheDir, "tachiyomi_sync_data.proto.gz")
        return try {
            cacheFile.outputStream().use { output ->
                output.write(ProtoBuf.encodeToByteArray(Backup.serializer(), backup))
                Uri.fromFile(cacheFile)
            }
        } catch (e: IOException) {
            logcat(LogPriority.ERROR, throwable = e) { "Failed to write sync data to cache" }
            null
        }
    }

    /**
     * Retrieves all manga from the local database.
     *
     * @return a list of all manga stored in the database
     */
    private suspend fun getAllMangaFromDB(): List<Manga> {
        return handler.awaitList { mangasQueries.getAllManga(::mapManga) }
    }

    private suspend fun getAllMangaThatNeedsSync(): List<Manga> {
        // KMK -->
        val mangas = handler.awaitList { mangasQueries.getMangasWithFavoriteTimestamp(::mapManga) }
        return withMergedChildren(mangas) { mergeId ->
            handler.awaitList { mergedQueries.selectMergedMangasById(mergeId, ::mapManga) }
        }
        // KMK <--
    }

    private suspend fun isMangaDifferent(
        localManga: Manga,
        remoteManga: BackupManga,
        // KMK -->
        compareLibraryState: Boolean = true,
        // KMK <--
    ): Boolean {
        val localChapters = handler.await {
            chaptersQueries.getChaptersByMangaId(
                localManga.id,
                0,
                // KMK -->
                Manga.CHAPTER_SHOW_NOT_BOOKMARKED,
                Manga.CHAPTER_SHOW_BOOKMARKED,
                // KMK <--
            ).executeAsList()
        }
        val localCategories = getCategories.await(localManga.id).map { it.order }

        if (areChaptersDifferent(localChapters, remoteManga.chapters)) {
            return true
        }

        if (localManga.version != remoteManga.version) {
            return true
        }

        // KMK -->
        // A child of a merged entry is restored outside the library, which never changes this device's library
        // state or categories, so only its chapters and details tell whether it needs restoring
        if (!compareLibraryState) {
            return false
        }

        // The merge can take the library state from the other side without changing the version
        if (localManga.favorite != remoteManga.favorite) {
            return true
        }
        // KMK <--

        if (localCategories.toSet() != remoteManga.categories.toSet()) {
            return true
        }

        return false
    }

    private fun areChaptersDifferent(localChapters: List<Chapters>, remoteChapters: List<BackupChapter>): Boolean {
        val localChapterMap = localChapters.associateBy { it.url }
        val remoteChapterMap = remoteChapters.associateBy { it.url }

        if (localChapterMap.size != remoteChapterMap.size) {
            return true
        }

        for ((url, localChapter) in localChapterMap) {
            val remoteChapter = remoteChapterMap[url]

            // If a matching remote chapter doesn't exist, or the version numbers are different, consider them different
            if (remoteChapter == null || localChapter.version != remoteChapter.version) {
                return true
            }
        }

        return false
    }

    /**
     * Filters the favorite and non-favorite manga from the backup and checks
     * if the favorite manga is different from the local database.
     * @param backup the Backup object containing the backup data.
     * @return a Pair of lists, where the first list contains different favorite manga
     * and the second list contains non-favorite manga.
     */
    private suspend fun filterFavoritesAndNonFavorites(backup: Backup): Pair<List<BackupManga>, List<BackupManga>> {
        val logTag = "filterFavoritesAndNonFavorites"
        // KMK -->
        val result: Pair<List<BackupManga>, List<BackupManga>>
        // KMK <--

        val elapsedTimeMillis = measureTimeMillis {
            val databaseManga = getAllMangaFromDB()
            val localMangaMap = databaseManga.associateBy {
                Pair(it.source, it.url)
            }

            logcat(LogPriority.DEBUG, logTag) { "Starting to filter favorites and non-favorites from backup data." }

            // KMK -->
            result = partitionRemoteManga(backup.backupManga, localMangaMap, ::isMangaDifferent)
            // KMK <--
        }

        // KMK -->
        val (favorites, nonFavorites) = result
        // KMK <--
        val minutes = elapsedTimeMillis / 60000
        val seconds = (elapsedTimeMillis % 60000) / 1000
        logcat(LogPriority.DEBUG, logTag) {
            "Filtering completed in ${minutes}m ${seconds}s. Favorites found: ${favorites.size}, " +
                "Non-favorites found: ${nonFavorites.size}"
        }

        return result
    }

    /**
     * Updates the non-favorite manga in the local database with their favorite status from the backup.
     * @param nonFavorites the list of non-favorite BackupManga objects from the backup.
     */
    private suspend fun updateNonFavorites(nonFavorites: List<BackupManga>) {
        val localMangaList = getAllMangaFromDB()

        val localMangaMap = localMangaList.associateBy { Pair(it.source, it.url) }

        nonFavorites.forEach { nonFavorite ->
            val key = Pair(nonFavorite.source, nonFavorite.url)
            localMangaMap[key]?.let { localManga ->
                // KMK -->
                if (takesOutOfLibrary(localManga, nonFavorite)) {
                    // KMK <--
                    val updatedManga = localManga.copy(favorite = nonFavorite.favorite)
                    mangaRestorer.updateManga(updatedManga)
                    // KMK -->
                    // Keep the synced time of the library change rather than the one the trigger stamps
                    nonFavorite.favoriteModifiedAt?.let {
                        handler.await { mangasQueries.setFavoriteModifiedAt(it, localManga.id) }
                    }
                    // KMK <--
                }
            }
        }
    }
}

// KMK -->
private typealias MangaKey = Pair<Long, String>

private val BackupManga.isMergedLibraryEntry: Boolean
    get() = favorite && source == MERGED_SOURCE_ID

private val BackupMergedMangaReference.childKey: MangaKey
    get() = Pair(mangaSourceId, mangaUrl)

/**
 * Adds the child entries of the merged library entries in [mangas], which sync needs to link a merged entry to its
 * sources on another device. Sync otherwise sends only entries with a library change time, which children outside
 * the library don't have.
 */
internal suspend fun withMergedChildren(
    mangas: List<Manga>,
    getChildren: suspend (mergeId: Long) -> List<Manga>,
): List<Manga> {
    val children = mangas
        .filter { it.favorite && it.source == MERGED_SOURCE_ID }
        .flatMap { getChildren(it.id) }
    return (mangas + children).distinctBy { it.id }
}

/**
 * Splits the remote entries into the ones to restore and the ones outside the library.
 *
 * Library entries are restored when this device doesn't have them or has a different copy. The child entries of a
 * merged library entry are restored outside the library the same way, so the merged entry's references can link to
 * them, and a merged entry whose children this device lacked, in the library or not, is restored again to link the
 * children it now gets.
 */
internal suspend fun partitionRemoteManga(
    remoteMangas: List<BackupManga>,
    localMangaMap: Map<MangaKey, Manga>,
    isMangaDifferent: suspend (local: Manga, remote: BackupManga, compareLibraryState: Boolean) -> Boolean,
): Pair<List<BackupManga>, List<BackupManga>> {
    val toRestore = mutableListOf<BackupManga>()
    val nonFavorites = mutableListOf<BackupManga>()

    val childKeys = remoteMangas
        .filter { it.isMergedLibraryEntry }
        .flatMap { it.mergedMangaReferences }
        .mapTo(mutableSetOf()) { it.childKey }
    val newChildKeys = mutableSetOf<MangaKey>()

    remoteMangas.forEach { remoteManga ->
        val key = Pair(remoteManga.source, remoteManga.url)
        val localManga = localMangaMap[key]
        // A child can be in the library too; either way the merged entry has to be restored after it to link it
        if (localManga == null && key in childKeys) {
            newChildKeys.add(key)
        }
        if (remoteManga.favorite) {
            if (localManga == null || isMangaDifferent(localManga, remoteManga, true)) {
                toRestore.add(remoteManga)
            }
        } else {
            nonFavorites.add(remoteManga)
            if (key in childKeys) {
                if (localManga == null) {
                    toRestore.add(remoteManga)
                } else if (isMangaDifferent(localManga, remoteManga, false)) {
                    toRestore.add(remoteManga)
                }
            }
        }
    }

    if (newChildKeys.isNotEmpty()) {
        val restoredKeys = toRestore.mapTo(mutableSetOf()) { Pair(it.source, it.url) }
        remoteMangas
            .filter { manga ->
                manga.isMergedLibraryEntry &&
                    Pair(manga.source, manga.url) !in restoredKeys &&
                    manga.mergedMangaReferences.any { it.childKey in newChildKeys }
            }
            .forEach { toRestore.add(it) }
    }

    return Pair(toRestore, nonFavorites)
}

/**
 * Whether a remote entry outside the library takes this device's copy out of the library. Only a removal carries a
 * library change time: an entry sent without one, such as the child of a merged entry, says nothing about the library.
 */
internal fun takesOutOfLibrary(localManga: Manga, remoteManga: BackupManga): Boolean {
    return localManga.favorite && !remoteManga.favorite && remoteManga.favoriteModifiedAt != null
}
// KMK <--
