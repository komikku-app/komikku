package eu.kanade.tachiyomi.data.track

import android.app.Application
import androidx.annotation.CallSuper
import eu.kanade.domain.track.interactor.AddTracks
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.track.service.TrackRequestLock
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.model.TrackMangaMetadata
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import okhttp3.OkHttpClient
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import tachiyomi.domain.track.model.Track as DomainTrack

abstract class BaseTracker(
    override val id: Long,
    override val name: String,
) : Tracker {

    val trackPreferences: TrackPreferences by injectLazy()
    val networkService: NetworkHelper by injectLazy()
    private val addTracks: AddTracks by injectLazy()
    private val insertTrack: InsertTrack by injectLazy()

    // KMK -->
    private val getTracks: GetTracks by injectLazy()
    private val delayedTrackingStore: DelayedTrackingStore by injectLazy()
    // KMK <--

    override val client: OkHttpClient
        get() = networkService.client

    // Application and remote support for reading dates
    override val supportsReadingDates: Boolean = false

    override val supportsPrivateTracking: Boolean = false

    // TODO: Store all scores as 10 point in the future maybe?
    override fun get10PointScore(track: DomainTrack): Double {
        return track.score
    }

    override fun indexToScore(index: Int): Double {
        return index.toDouble()
    }

    @CallSuper
    override fun logout() {
        trackPreferences.setCredentials(this, "", "")
    }

    override val isLoggedIn: Boolean
        get() = getUsername().isNotEmpty() &&
            getPassword().isNotEmpty()

    override val isLoggedInFlow: Flow<Boolean> by lazy {
        combine(
            trackPreferences.trackUsername(this).changes(),
            trackPreferences.trackPassword(this).changes(),
        ) { username, password ->
            username.isNotEmpty() && password.isNotEmpty()
        }
    }

    override fun getUsername() = trackPreferences.trackUsername(this).get()

    override fun getPassword() = trackPreferences.trackPassword(this).get()

    override fun saveCredentials(username: String, password: String) {
        trackPreferences.setCredentials(this, username, password)
    }

    override suspend fun register(item: Track, mangaId: Long, /* KMK --> */ replaceExisting: Boolean /* KMK <-- */) {
        item.manga_id = mangaId
        try {
            addTracks.bind(this, item, mangaId, /* KMK --> */ replaceExisting /* KMK <-- */)
        } catch (e: Throwable) {
            withUIContext { Injekt.get<Application>().toast(e.message) }
        }
    }

    override suspend fun setRemoteStatus(track: Track, status: Long) = /* KMK --> */ edit(track) /* KMK <-- */ {
        track.status = status
        if (track.status == getCompletionStatus() && track.total_chapters != 0L) {
            track.last_chapter_read = track.total_chapters.toDouble()
        }
        updateRemote(track, /* KMK --> */ dropQueuedChapter = true /* KMK <-- */)
    }

    override suspend fun setRemoteLastChapterRead(
        track: Track,
        chapterNumber: Int,
        // KMK -->
        onlyRaise: Boolean,
    ): Track = edit(track) {
        if (onlyRaise && chapterNumber < track.last_chapter_read) return@edit track
        // KMK <--
        if (
            track.last_chapter_read == 0.0 &&
            track.last_chapter_read < chapterNumber &&
            track.status != getRereadingStatus()
        ) {
            track.status = getReadingStatus()
        }
        track.last_chapter_read = chapterNumber.toDouble()
        if (track.total_chapters != 0L && track.last_chapter_read.toLong() == track.total_chapters) {
            track.status = getCompletionStatus()
            track.finished_reading_date = System.currentTimeMillis()
        }
        updateRemote(track, /* KMK --> */ dropQueuedChapter = !onlyRaise /* KMK <-- */)
        // KMK -->
        track
        // KMK <--
    }

    override suspend fun setRemoteScore(track: Track, scoreString: String) = /* KMK --> */ edit(track) /* KMK <-- */ {
        track.score = indexToScore(getScoreList().indexOf(scoreString))
        updateRemote(track)
    }

    override suspend fun setRemoteStartDate(track: Track, epochMillis: Long) = /* KMK --> */ edit(track) /* KMK <-- */ {
        track.started_reading_date = epochMillis
        updateRemote(track)
    }

    override suspend fun setRemoteFinishDate(track: Track, epochMillis: Long) = /* KMK --> */ edit(track) /* KMK <-- */ {
        track.finished_reading_date = epochMillis
        updateRemote(track)
    }

    override suspend fun setRemotePrivate(track: Track, private: Boolean) = /* KMK --> */ edit(track) /* KMK <-- */ {
        track.private = private
        updateRemote(track)
    }

    override suspend fun getMangaMetadata(track: DomainTrack): TrackMangaMetadata {
        throw NotImplementedError("Not implemented.")
    }

    // SY -->
    override suspend fun searchById(id: String): TrackSearch? {
        throw NotImplementedError("Not implemented.")
    }
    // SY <--

    // KMK -->
    /**
     * Runs [block] once no other request for the entry is running, with [track] brought up to date first: the one
     * before may have changed it, and [block] sends and stores all of it.
     */
    private suspend fun <T> edit(track: Track, block: suspend () -> T): T {
        return TrackRequestLock.of(track.manga_id, id).withLock {
            // Without the row ID: the library update may have stored the same entry in another row
            val edited = track.toDomainTrack(idRequired = false)?.copy(id = -1L)
            getTracks.await(track.manga_id)
                .find { edited != null && it.isSameEntryAs(edited) }
                ?.toDbTrack()
                ?.let {
                    track.id = it.id
                    track.library_id = it.library_id
                    track.total_chapters = it.total_chapters
                    track.copyPersonalFrom(it)
                }
            block()
        }
    }

    /**
     * @param dropQueuedChapter whether a chapter of [track] that still waits to be sent is dropped, because sending it
     * later would undo this edit.
     */
    // KMK <--
    private suspend fun updateRemote(
        track: Track,
        // KMK -->
        dropQueuedChapter: Boolean = false,
        // KMK <--
    ): Unit = withIOContext {
        try {
            update(track)
            track.toDomainTrack(idRequired = false)?.let {
                // KMK -->
                // When it isn't, another entry may have the row ID now, with its own chapter waiting
                if (insertTrack.awaitIfStillTracked(it) && dropQueuedChapter) {
                    track.id?.let(delayedTrackingStore::remove)
                }
                // KMK <--
            }
            // KMK -->
            // Throwable, not Exception: Komga and Suwayomi update through the extension (its client, its headers),
            // where an Error (TODO(), a class missing from the app) would crash the app when editing the track
        } catch (e: Throwable) {
            // KMK <--
            logcat(LogPriority.ERROR, e) { "Failed to update remote track data id=$id" }
            withUIContext { Injekt.get<Application>().toast(e.message) }
        }
    }
}
