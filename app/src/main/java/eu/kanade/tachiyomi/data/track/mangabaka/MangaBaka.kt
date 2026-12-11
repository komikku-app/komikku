package eu.kanade.tachiyomi.data.track.mangabaka

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaOAuth
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaSession
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.injectLazy
import tachiyomi.domain.track.model.Track as DomainTrack

// KMK -->
class MangaBaka(id: Long) : BaseTracker(id, "MangaBaka"), DeletableTracker {
    private val json: Json by injectLazy()
    private val interceptor by lazy { MangaBakaInterceptor(this) }
    private val api by lazy { MangaBakaApi(id, client, interceptor) }
    private val scorePreference = trackPreferences.mangabakaScoreType
    private val defaultStatusPreference = trackPreferences.mangabakaDefaultStatus
    override val supportsReadingDates = true
    override val supportsPrivateTracking = true

    override fun getLogo() = R.drawable.brand_mangabaka
    override fun getStatusList() = listOf(READING, COMPLETED, PAUSED, DROPPED, PLAN_TO_READ, REREADING, CONSIDERING)
    override fun getStatus(status: Long): StringResource? = when (status) {
        READING -> MR.strings.reading
        COMPLETED -> MR.strings.completed
        PAUSED -> MR.strings.paused
        DROPPED -> MR.strings.dropped
        PLAN_TO_READ -> MR.strings.plan_to_read
        REREADING -> MR.strings.repeating
        CONSIDERING -> KMR.strings.tracker_status_considering
        else -> null
    }
    override fun getReadingStatus() = READING
    override fun getRereadingStatus() = REREADING
    override fun getCompletionStatus() = COMPLETED
    override fun get10PointScore(track: DomainTrack) = track.score / 10.0
    override val isLoggedIn: Boolean
        get() = restoreToken()?.accessToken?.isNotEmpty() == true
    override val isLoggedInFlow by lazy {
        trackPreferences.trackToken(this).changes().map { decodeToken(it)?.accessToken?.isNotEmpty() == true }
    }
    override fun getUsername(): String = restoreSession()?.username?.takeIf { it.isNotBlank() } ?: super.getUsername()
    override fun indexToScore(index: Int) = scoreRange().elementAt(index).toDouble()
    override fun getScoreList(): ImmutableList<String> = scoreRange().map(Int::toString).toImmutableList()
    override fun displayScore(track: DomainTrack) = track.score.toInt().toString()
    override fun hasNotStartedReading(status: Long) = status == PLAN_TO_READ || status == CONSIDERING

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        if (didReadChapter) {
            track.applyChapterProgressUpdate()
        }
        return api.update(track, didReadChapter)
    }
    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        val remote = api.find(track)
        if (remote != null) {
            // Keep the remote privacy flag: the update below would otherwise publish a private entry.
            track.copyPersonalFrom(remote)
            track.title = remote.title
            track.remote_id = remote.remote_id
            if (track.status != COMPLETED && track.status != REREADING && hasReadChapters) track.status = READING
            return update(track)
        }
        track.status = if (hasReadChapters) READING else getDefaultStatus()
        track.score = 0.0
        return api.add(track)
    }
    override suspend fun search(query: String): List<TrackSearch> {
        val idQuery = query.takeIf { it.startsWith("id:", true) }?.substringAfter(':')?.trim()?.toLongOrNull()
        return if (idQuery != null) api.searchById(idQuery)?.let(::listOf).orEmpty() else api.search(query)
    }
    override suspend fun refresh(track: Track): Track {
        val remote = api.find(track) ?: error("Could not find manga in MangaBaka library")
        track.copyPersonalFrom(remote)
        track.title = remote.title
        track.total_chapters = remote.total_chapters
        return track
    }
    override suspend fun login(username: String, password: String) {
        throw IllegalStateException("MangaBaka requires OAuth sign-in")
    }
    suspend fun loginWithOAuth(code: String, state: String) {
        val verifier = MangaBakaApi.consumeVerifier(state)
            ?: throw IllegalStateException("MangaBaka sign-in expired; try again")
        val loginAttempt = interceptor.beginLogin()
        val token = api.exchange(code, verifier)
        if (!interceptor.setAuthForLogin(token, loginAttempt, name)) {
            throw IllegalStateException("MangaBaka sign-in was cancelled; try again")
        }
        // The token is already valid at this point, so a failing profile request must not log out.
        val profile = runCatching { api.profile() }.getOrNull()
        val username = profile?.nickname ?: profile?.preferredUsername ?: profile?.id ?: name
        val loginCompleted = interceptor.completeLogin(loginAttempt, username) {
            if (profile != null) {
                scorePreference.set(
                    when (profile.ratingSteps) {
                        1 -> STEP_1
                        5 -> STEP_5
                        10 -> STEP_10
                        20 -> STEP_20
                        25 -> STEP_25
                        else -> STEP_1
                    },
                )
                storeDefaultStatus(profile.libraryDefaultStatus)
            }
        }
        if (!loginCompleted) {
            throw IllegalStateException("MangaBaka sign-in was cancelled; try again")
        }
    }
    fun saveToken(token: MangaBakaOAuth?) {
        val pref = trackPreferences.trackToken(this)
        if (token == null) {
            pref.delete()
        } else {
            saveSession(token, getUsername())
        }
    }
    fun saveSession(token: MangaBakaOAuth, username: String) {
        trackPreferences.trackToken(this).set(json.encodeToString(MangaBakaSession(token.withAbsoluteExpiry(), username)))
    }
    fun restoreToken(): MangaBakaOAuth? = decodeToken(trackPreferences.trackToken(this).get())?.withAbsoluteExpiry()
    private fun restoreSession(): MangaBakaSession? = runCatching {
        json.decodeFromString<MangaBakaSession>(trackPreferences.trackToken(this).get())
    }.getOrNull()
    private fun decodeToken(value: String): MangaBakaOAuth? =
        runCatching { json.decodeFromString<MangaBakaSession>(value).token }
            .recoverCatching { json.decodeFromString<MangaBakaOAuth>(value) }
            .getOrNull()
            ?.withAbsoluteExpiry()
    override fun logout() {
        interceptor.logout()
    }
    fun logoutCredentials() {
        trackPreferences.trackToken(this).delete()
        super.logout()
    }
    override suspend fun delete(track: DomainTrack) = api.delete(track.remoteId)

    private fun getDefaultStatus(): Long = when (defaultStatusPreference.get()) {
        PREF_CONSIDERING -> CONSIDERING
        PREF_PTR -> PLAN_TO_READ
        else -> PLAN_TO_READ
    }
    private fun storeDefaultStatus(defaultStatus: String?) = when (defaultStatus?.lowercase()) {
        PREF_PTR -> defaultStatusPreference.set(PREF_PTR)
        PREF_CONSIDERING -> defaultStatusPreference.set(PREF_CONSIDERING)
        // Keep the stored choice when the profile response has no usable value.
        else -> Unit
    }
    private fun scoreRange() = when (scorePreference.get()) {
        STEP_5 -> 0..100 step 5
        STEP_10 -> 0..100 step 10
        STEP_20 -> 0..100 step 20
        STEP_25 -> 0..100 step 25
        else -> 0..100
    }
    companion object {
        const val READING = 1L
        const val COMPLETED = 2L
        const val PAUSED = 3L
        const val DROPPED = 4L
        const val PLAN_TO_READ = 5L
        const val REREADING = 6L
        const val CONSIDERING = 7L
        const val PREF_CONSIDERING = "considering"
        const val PREF_PTR = "plan_to_read"
        const val STEP_1 = "STEP_1"
        const val STEP_5 = "STEP_5"
        const val STEP_10 = "STEP_10"
        const val STEP_20 = "STEP_20"
        const val STEP_25 = "STEP_25"
    }
}
// KMK -->
internal fun Track.applyChapterProgressUpdate() {
    if (status == MangaBaka.COMPLETED) return

    if (total_chapters > 0 && last_chapter_read.toLong() == total_chapters) {
        status = MangaBaka.COMPLETED
        finished_reading_date = System.currentTimeMillis()
    } else if (status != MangaBaka.REREADING) {
        status = MangaBaka.READING
        if (last_chapter_read == 1.0 && started_reading_date == 0L) started_reading_date = System.currentTimeMillis()
    }
}
// KMK <--
// KMK <--
