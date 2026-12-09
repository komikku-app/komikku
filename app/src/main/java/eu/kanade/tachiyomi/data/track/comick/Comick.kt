package eu.kanade.tachiyomi.data.track.comick

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.comick.dto.ComickOAuth
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.ConcurrentHashMap
import tachiyomi.domain.track.model.Track as DomainTrack

// KMK -->
class Comick(id: Long) : BaseTracker(id, "ComicK"), DeletableTracker {
    private val json: Json by injectLazy()
    private val interceptorDelegate = lazy { ComickInterceptor(this) }
    private val interceptor by interceptorDelegate
    private val api by lazy { ComickApi(id, client, interceptor, trackPreferences) }

    override val isLoggedIn: Boolean
        get() = restoreToken() != null

    override val isLoggedInFlow by lazy {
        trackPreferences.trackToken(this).changes().map { it.isNotBlank() }
    }
    // KMK -->
    private val updateLocks = Array(128) { Mutex() }
    private val latestUpdateStates = ConcurrentHashMap<Long, UpdateState>()

    private data class UpdateState(
        val lastChapterRead: Double,
        val status: Long,
        val score: Double,
    )
    // KMK <--

    override fun getLogo() = R.drawable.brand_comick
    override fun getStatusList() = listOf(READING, COMPLETED, ON_HOLD, DROPPED, PLAN_TO_READ)
    override fun getStatus(status: Long): StringResource? = when (status) {
        READING -> KMR.strings.comick_status_reading
        COMPLETED -> KMR.strings.comick_status_completed
        ON_HOLD -> KMR.strings.comick_status_on_hold
        DROPPED -> KMR.strings.comick_status_dropped
        PLAN_TO_READ -> KMR.strings.comick_status_plan_to_read
        else -> null
    }
    override fun getReadingStatus() = READING
    override fun getRereadingStatus() = -1L
    override fun getCompletionStatus() = COMPLETED
    override fun getScoreList(): ImmutableList<String> = (0..10).map(Int::toString).toImmutableList()
    override fun displayScore(track: DomainTrack) = track.score.toInt().toString()
    override fun hasNotStartedReading(status: Long) = status == PLAN_TO_READ

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        if (track.status != COMPLETED && track.status != READING && didReadChapter) track.status = READING
        // KMK -->
        val lock = updateLocks[Math.floorMod(track.remote_id.hashCode(), updateLocks.size)]
        return lock.withLock {
            val sessionRevision = interceptor.syncAuthState()
            latestUpdateStates[track.remote_id]?.let { latest ->
                if (didReadChapter) {
                    if (track.last_chapter_read < latest.lastChapterRead) {
                        track.last_chapter_read = latest.lastChapterRead
                    }
                    track.score = latest.score
                    track.status = latest.status
                }
            }
            api.updateLibManga(track).also {
                if (interceptor.syncAuthState() == sessionRevision) {
                    latestUpdateStates[track.remote_id] = UpdateState(track.last_chapter_read, track.status, track.score)
                    trimUpdateCache(latestUpdateStates)
                }
            }
        }
        // KMK <--
    }

    private fun <K, V> trimUpdateCache(cache: ConcurrentHashMap<K, V>, limit: Int = 128) {
        if (cache.size > limit) {
            cache.keys.firstOrNull()?.let(cache::remove)
        }
    }

    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        val remote = api.findLibManga(track)
        return if (remote != null) {
            track.copyPersonalFrom(remote)
            update(track)
        } else {
            track.status = if (hasReadChapters) READING else PLAN_TO_READ
            track.score = 0.0
            api.addLibManga(track)
        }
    }

    override suspend fun search(query: String): List<TrackSearch> {
        if (query.startsWith(SEARCH_ID_PREFIX)) {
            val hid = query.substringAfter(SEARCH_ID_PREFIX).trim()
            return api.getMangaDetails(hid)?.let(::listOf) ?: emptyList()
        }
        return api.search(query)
    }

    override suspend fun refresh(track: Track): Track {
        val remote = api.findLibManga(track) ?: error("Could not find manga in Comick library")
        track.copyPersonalFrom(remote)
        return track
    }

    override suspend fun login(username: String, password: String) {
        throw IllegalStateException("Comick requires OAuth sign-in")
    }

    suspend fun loginWithOAuth(code: String, state: String) {
        val oauth = api.getAccessToken(code, state)
        interceptor.setAuth(oauth)
    }

    fun authUrl() = api.authUrl()

    fun saveToken(oauth: ComickOAuth?) {
        val pref = trackPreferences.trackToken(this)
        if (oauth == null) pref.delete() else pref.set(json.encodeToString(oauth))
    }

    // KMK -->
    internal fun onAuthChanged() {
        latestUpdateStates.clear()
    }
    // KMK <--

    fun restoreToken(): ComickOAuth? = runCatching {
        json.decodeFromString<ComickOAuth>(trackPreferences.trackToken(this).get())
    }.getOrNull()

    fun verifyOAuthState(state: String) = api.verifyOAuthState(state)

    override fun logout() {
        if (interceptorDelegate.isInitialized()) interceptor.setAuth(null)
        super.logout()
        trackPreferences.trackToken(this).delete()
        // KMK -->
        latestUpdateStates.clear()
        // KMK <--
    }

    override suspend fun delete(track: DomainTrack) = api.deleteLibManga(track)

    companion object {
        const val READING = 1L
        const val COMPLETED = 2L
        const val ON_HOLD = 3L
        const val DROPPED = 4L
        const val PLAN_TO_READ = 5L
        private const val SEARCH_ID_PREFIX = "id:"
    }
}
// KMK <--
