package eu.kanade.tachiyomi.data.track.komga

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import exh.source.KOMGA_IDS
import exh.source.MERGED_SOURCE_ID
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.GetMergedReferencesById
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.injectLazy
import tachiyomi.domain.track.model.Track as DomainTrack

class Komga(id: Long) : BaseTracker(id, "Komga"), EnhancedTracker {
    // KMK -->
    private val getManga: Lazy<GetManga> = injectLazy()
    private val getMergedReferencesById: Lazy<GetMergedReferencesById> = injectLazy()
    private val sourceManager: Lazy<SourceManager> = injectLazy()
    // KMK <--

    companion object {
        const val UNREAD = 1L
        const val READING = 2L
        const val COMPLETED = 3L
    }

    val api by lazy { KomgaApi(id) }

    override fun getLogo() = R.drawable.brand_komga

    override fun getStatusList(): List<Long> = listOf(UNREAD, READING, COMPLETED)

    override fun getStatus(status: Long): StringResource? = when (status) {
        UNREAD -> MR.strings.unread
        READING -> MR.strings.reading
        COMPLETED -> MR.strings.completed
        else -> null
    }

    override fun getReadingStatus(): Long = READING

    override fun getRereadingStatus(): Long = -1

    override fun getCompletionStatus(): Long = COMPLETED

    override fun getScoreList(): ImmutableList<String> = persistentListOf()

    override fun displayScore(track: DomainTrack): String = ""

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        if (track.status != COMPLETED) {
            if (didReadChapter) {
                if (track.last_chapter_read.toLong() == track.total_chapters && track.total_chapters > 0) {
                    track.status = COMPLETED
                } else {
                    track.status = READING
                }
            }
        }

        return api.updateProgress(getSource(track), track)
    }

    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        return track
    }

    override suspend fun search(query: String): List<TrackSearch> {
        TODO("Not yet implemented: search")
    }

    override suspend fun refresh(track: Track): Track {
        val remoteTrack = api.getTrackSearch(getSource(track), track.tracking_url)
        track.copyPersonalFrom(remoteTrack)
        track.total_chapters = remoteTrack.total_chapters
        return track
    }

    override suspend fun login(username: String, password: String) {
        saveCredentials("user", "pass")
    }

    // [Tracker].isLogged works by checking that credentials are saved.
    // By saving dummy, unused credentials, we can activate the tracker simply by login/logout
    override fun loginNoop() {
        saveCredentials("user", "pass")
    }

    // KMK -->
    override fun getAcceptedSources() = KOMGA_IDS
    // KMK <--

    override suspend fun match(manga: Manga): TrackSearch? =
        try {
            api.getTrackSearch(getSource(manga.source), manga.url)
            // KMK -->
            // Throwable, not Exception: matching reads the extension (its client, its headers), where an Error
            // (TODO(), a class missing from the app) would crash the app when adding a title to the library
        } catch (e: Throwable) {
            // KMK <--
            null
        }

    override fun isTrackFrom(track: DomainTrack, manga: Manga, source: Source?): Boolean =
        track.trackerId == id &&
            track.remoteUrl.komgaPath()?.let { it == manga.url.komgaPath() } == true &&
            source?.let { accept(it) } == true

    override fun migrateTrack(track: DomainTrack, manga: Manga, newSource: Source): DomainTrack? =
        if (accept(newSource) && manga.url.komgaPath() != null) {
            track.copy(remoteUrl = manga.url)
        } else {
            null
        }

    // KMK -->
    override fun hasNotStartedReading(status: Long): Boolean = status == UNREAD
    // KMK <--

    private suspend fun getSource(track: Track): HttpSource {
        val sourceId = getManga.value.await(track.manga_id)!!.source
        // KMK -->
        if (sourceId == MERGED_SOURCE_ID) {
            // A merged entry's track belongs to one of its Komga entries: use the source of the entry the track
            // points at, found by its API path, which stays the same when the server's address changes
            val trackPath = track.tracking_url.komgaPath()
            getMergedReferencesById.value.await(track.manga_id)
                .firstOrNull { trackPath != null && it.mangaUrl.komgaPath() == trackPath }
                ?.let { sourceManager.value.get(it.mangaSourceId) as? HttpSource }
                ?.takeIf { accept(it) }
                ?.let { return it }
            // Otherwise the Komga source the track's address points at
            val komgaSources = sourceManager.value.getOnlineSources().filter { accept(it) }
            return komgaSources
                .firstOrNull { it.baseUrl.isNotBlank() && track.tracking_url.startsWith(it.baseUrl.trimEnd('/') + "/") }
                // The server's address changed: the track can only belong to the one Komga source in use
                ?: komgaSources.singleOrNull { it.baseUrl.isNotBlank() }
                ?: throw Exception("Komga extension not installed")
        }
        // KMK <--
        return getSource(sourceId)
    }

    // Requests go through the source so they carry the extension's authentication
    private suspend fun getSource(sourceId: Long): HttpSource =
        sourceManager.value.get(sourceId) as? HttpSource ?: throw Exception("Komga extension not installed")
}
