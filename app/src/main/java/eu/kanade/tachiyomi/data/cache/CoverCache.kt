package eu.kanade.tachiyomi.data.cache

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.storage.DiskUtil
import exh.log.xLogE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Class used to create cover cache.
 * It is used to store the covers of the library.
 * Names of files are created with the md5 of the thumbnail URL.
 *
 * @param context the application context.
 * @constructor creates an instance of the cover cache.
 */
class CoverCache(
    private val context: Context,
    private val storageManager: StorageManager = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
) {

    companion object {
        private const val COVERS_DIR = "covers"
        private const val CUSTOM_COVERS_DIR = "covers/custom"

        // KMK -->
        /** Length of the stable part of a custom cover's file name in the storage folder. */
        private const val DURABLE_KEY_LENGTH = 12
        private val DURABLE_KEY_REGEX = Regex("""\[([0-9a-f]{$DURABLE_KEY_LENGTH})]""")
        // KMK <--
    }

    /**
     * Cache directory used for cache management.
     */
    private val cacheDir = getCacheDir(COVERS_DIR)

    private val customCoverCacheDir = getCacheDir(CUSTOM_COVERS_DIR)

    // KMK -->
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Custom cover key -> file name in the storage folder's `covers` directory. */
    private val durableCoverNames = ConcurrentHashMap<String, String>()

    @Volatile
    private var durableIndexLoaded = false

    init {
        scope.launch { reloadDurableCovers() }
        storageManager.changes.onEach { reloadDurableCovers() }.launchIn(scope)
    }
    // KMK <--

    /**
     * Returns the cover from cache.
     *
     * @param mangaThumbnailUrl thumbnail url for the manga.
     * @return cover image.
     */
    fun getCoverFile(mangaThumbnailUrl: String?): File? {
        return mangaThumbnailUrl?.let {
            File(cacheDir, DiskUtil.hashKeyForDisk(it))
        }
    }

    /**
     * Returns the custom cover from cache.
     *
     * @param mangaId the manga id.
     * @return cover image.
     */
    fun getCustomCoverFile(mangaId: Long?): File {
        return File(customCoverCacheDir, DiskUtil.hashKeyForDisk(mangaId.toString()))
    }

    // KMK -->
    /**
     * Whether the manga has a custom cover, either in the cache or in the storage folder.
     */
    fun hasCustomCover(manga: Manga): Boolean {
        return getCustomCoverFile(manga.id).exists() ||
            durableCoverName(manga.source, manga.url) != null
    }

    fun hasCustomCover(mangaCover: MangaCover): Boolean {
        return getCustomCoverFile(mangaCover.mangaId).exists() ||
            durableCoverName(mangaCover.sourceId, mangaCover.ogMangaUrl) != null
    }

    /**
     * Opens the manga's custom cover, from the cache or, if it only exists there, the storage folder.
     */
    fun openCustomCover(manga: Manga): InputStream? {
        val cacheFile = getCustomCoverFile(manga.id)
        if (cacheFile.exists()) return cacheFile.inputStream()
        return openDurableCustomCover(manga.source, manga.url)
    }

    fun openDurableCustomCover(mangaCover: MangaCover): InputStream? {
        return openDurableCustomCover(mangaCover.sourceId, mangaCover.ogMangaUrl)
    }

    /**
     * Copies the custom cover from the storage folder into the cache when the cache doesn't have it,
     * e.g. after reinstalling the app or restoring a backup.
     */
    fun hydrateCustomCover(manga: Manga): Boolean {
        return hydrateCustomCover(manga.id, manga.source, manga.url)
    }

    fun hydrateCustomCover(mangaCover: MangaCover): Boolean {
        return hydrateCustomCover(mangaCover.mangaId, mangaCover.sourceId, mangaCover.ogMangaUrl)
    }
    // KMK <--

    /**
     * Saves the given stream as the manga's custom cover to cache.
     *
     * @param manga the manga.
     * @param inputStream the stream to copy.
     * @throws IOException if there's any error.
     */
    @Throws(IOException::class)
    fun setCustomCoverToCache(manga: Manga, inputStream: InputStream) {
        val cacheFile = getCustomCoverFile(manga.id)
        cacheFile.parentFile?.mkdirs()
        inputStream.use { input ->
            cacheFile.outputStream().use { input.copyTo(it) }
        }
        // KMK -->
        writeDurableCustomCover(manga, cacheFile)
        // KMK <--
    }

    /**
     * Delete the cover files of the manga from the cache.
     *
     * @param manga the manga.
     * @param deleteCustomCover whether the custom cover should be deleted.
     * @return number of files that were deleted.
     */
    fun deleteFromCache(manga: Manga, deleteCustomCover: Boolean = false): Int {
        var deleted = 0

        getCoverFile(manga.thumbnailUrl)?.let {
            if (it.exists() && it.delete()) ++deleted
        }

        if (deleteCustomCover) {
            if (this.deleteCustomCover(manga)) ++deleted
        }

        return deleted
    }

    /**
     * Delete custom cover of the manga from the cache and the storage folder.
     *
     * @param manga the manga.
     * @return whether the cover was deleted.
     */
    fun deleteCustomCover(manga: Manga): Boolean {
        val deletedFromCache = getCustomCoverFile(manga.id).let {
            it.exists() && it.delete()
        }
        // KMK -->
        val deletedFromStorage = deleteDurableCustomCover(manga)
        return deletedFromCache || deletedFromStorage
        // KMK <--
    }

    // KMK -->
    /**
     * Reads the custom covers kept in the storage folder into [durableCoverNames], so lookups
     * during rendering don't have to touch the file system.
     */
    private fun reloadDurableCovers() {
        val names = HashMap<String, String>()
        coversDirectory()?.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name ?: return@forEach
            val key = DURABLE_KEY_REGEX.find(name)?.groupValues?.getOrNull(1) ?: return@forEach
            names[key] = name
        }
        durableCoverNames.clear()
        durableCoverNames.putAll(names)
        durableIndexLoaded = true
    }

    private fun durableCoverName(sourceId: Long, mangaUrl: String?): String? {
        if (mangaUrl == null) return null
        return durableCoverNames[durableKey(sourceId, mangaUrl)]
    }

    private fun durableKey(sourceId: Long, mangaUrl: String): String {
        // manga id changes when a backup is restored, the source url doesn't
        return DiskUtil.hashKeyForDisk("$sourceId|$mangaUrl").take(DURABLE_KEY_LENGTH)
    }

    private fun durableCoverFileName(title: String, key: String, extension: String): String {
        val suffix = " [$key].$extension"
        val baseName = DiskUtil.buildValidFilename(
            title,
            DiskUtil.MAX_FILE_NAME_BYTES - suffix.toByteArray().size,
            disallowNonAscii = libraryPreferences.disallowNonAsciiFilenames.get(),
        )
        return baseName + suffix
    }

    private fun writeDurableCustomCover(manga: Manga, sourceFile: File) {
        val directory = coversDirectory() ?: return
        try {
            val extension = ImageUtil.findImageType { sourceFile.inputStream() }?.extension ?: "jpg"
            val key = durableKey(manga.source, manga.url)
            val name = durableCoverFileName(manga.title, key, extension)
            deleteDurableCustomCovers(directory, key)
            val target = directory.createFile(name) ?: return
            sourceFile.inputStream().use { input ->
                target.openOutputStream().use { input.copyTo(it) }
            }
            durableCoverNames[key] = name
        } catch (e: Exception) {
            xLogE("Failed to store the custom cover of ${manga.title} in the storage folder", e)
        }
    }

    private fun deleteDurableCustomCover(manga: Manga): Boolean {
        val directory = coversDirectory() ?: return false
        return deleteDurableCustomCovers(directory, durableKey(manga.source, manga.url)) > 0
    }

    private fun deleteDurableCustomCovers(directory: UniFile, key: String): Int {
        var deleted = 0
        directory.listFiles()
            ?.filter { file ->
                file.name?.let { DURABLE_KEY_REGEX.find(it)?.groupValues?.getOrNull(1) == key } == true
            }
            .orEmpty()
            .forEach { file ->
                if (file.delete()) ++deleted
            }
        durableCoverNames.remove(key)
        return deleted
    }

    private fun openDurableCustomCover(sourceId: Long, mangaUrl: String?): InputStream? {
        if (mangaUrl == null) return null
        var name = durableCoverName(sourceId, mangaUrl)
        if (name == null) {
            if (durableIndexLoaded) return null
            // The folder may have changed, or the cover was added outside the app
            reloadDurableCovers()
            name = durableCoverName(sourceId, mangaUrl) ?: return null
        }
        val directory = coversDirectory() ?: return null
        return directory.findFile(name)?.openInputStream()
    }

    private fun hydrateCustomCover(mangaId: Long, sourceId: Long, mangaUrl: String?): Boolean {
        val cacheFile = getCustomCoverFile(mangaId)
        if (cacheFile.exists()) return true
        if (mangaUrl == null) return false
        // Check the index before touching the storage folder, most covers don't have a custom one
        var name = durableCoverName(sourceId, mangaUrl)
        if (name == null) {
            if (durableIndexLoaded) return false
            reloadDurableCovers()
            name = durableCoverName(sourceId, mangaUrl) ?: return false
        }
        return try {
            val directory = coversDirectory() ?: return false
            val source = directory.findFile(name) ?: return false
            cacheFile.parentFile?.mkdirs()
            source.openInputStream().use { input ->
                cacheFile.outputStream().use { input.copyTo(it) }
            }
            true
        } catch (e: Exception) {
            xLogE("Failed to restore a custom cover from the storage folder", e)
            false
        }
    }

    private fun coversDirectory(): UniFile? = storageManager.getCoversDirectory()
    // KMK <--

    private fun getCacheDir(dir: String): File {
        return context.getExternalFilesDir(dir)
            ?: File(context.filesDir, dir).also { it.mkdirs() }
    }
}
