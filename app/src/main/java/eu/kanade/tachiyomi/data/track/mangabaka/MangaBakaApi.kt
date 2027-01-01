package eu.kanade.tachiyomi.data.track.mangabaka

import android.net.Uri
import androidx.core.net.toUri
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaItem
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaItemResult
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaLibraryEntry
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaLibraryResult
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaOAuth
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaSearchResult
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaUserProfile
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaUserProfileResponse
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.DELETE
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.PUT
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.jsonMime
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.injectLazy
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.round

// KMK -->
class MangaBakaApi(private val trackerId: Long, baseClient: OkHttpClient, interceptor: MangaBakaInterceptor) {
    private val json: Json by injectLazy()
    private val client = baseClient.newBuilder().addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().header("User-Agent", "Komikku/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})").build())
    }.build()
    private val authClient = client.newBuilder().addInterceptor(interceptor).build()
    private val libraryLocks = ConcurrentHashMap<Long, Mutex>()

    suspend fun add(track: Track): Track = withIOContext {
        withLibraryLock(track.remote_id) {
            val body = trackBody(track).toRequestBody(jsonMime)
            authClient.newCall(POST("$LIBRARY/${track.remote_id}", body = body)).awaitSuccess().close()
        }
        track
    }
    suspend fun update(track: Track, didReadChapter: Boolean = false): Track = withIOContext {
        withLibraryLock(track.remote_id) {
            val remoteEntry = if (didReadChapter) getLibraryEntry(track.remote_id) else null
            authClient.newCall(
                PUT(
                    "$LIBRARY/${track.remote_id}",
                    body = trackBody(track, didReadChapter, remoteEntry).toRequestBody(jsonMime),
                ),
            ).awaitSuccess().close()
        }
        track
    }
    private suspend fun <T> withLibraryLock(id: Long, block: suspend () -> T): T =
        libraryLocks.computeIfAbsent(id) { Mutex() }.withLock { block() }
    internal fun trackBody(
        track: Track,
        didReadChapter: Boolean = false,
        remoteEntry: MangaBakaLibraryEntry? = null,
    ) = buildJsonObject {
        val progress = track.progressForUpdate(didReadChapter, remoteEntry)
        put("state", track.stateForUpdate(didReadChapter, remoteEntry, progress))
        put("progress_chapter", progress.takeIf { it > 0 })
        put("is_private", track.privacyForUpdate(didReadChapter, remoteEntry))
        put("rating", track.ratingForUpdate(didReadChapter, remoteEntry))
        put("start_date", track.startDateForUpdate(didReadChapter, remoteEntry))
        put("finish_date", track.finishDateForUpdate(didReadChapter, remoteEntry, progress))
    }.toString()

    private fun Track.progressForUpdate(
        didReadChapter: Boolean,
        remoteEntry: MangaBakaLibraryEntry?,
    ): Double = if (didReadChapter) {
        maxOf(last_chapter_read, remoteEntry?.progressChapter ?: 0.0)
    } else {
        last_chapter_read
    }

    private fun Track.stateForUpdate(
        didReadChapter: Boolean,
        remoteEntry: MangaBakaLibraryEntry?,
        progress: Double,
    ): String = when {
        !didReadChapter || remoteEntry == null -> status.toApiState()
        remoteEntry.state == "completed" || completesEntry(progress) -> "completed"
        remoteEntry.state == "plan_to_read" || remoteEntry.state == "considering" -> status.toApiState()
        else -> remoteEntry.state
    }

    private fun Track.privacyForUpdate(
        didReadChapter: Boolean,
        remoteEntry: MangaBakaLibraryEntry?,
    ): Boolean = if (didReadChapter && remoteEntry != null) remoteEntry.isPrivate else this.private

    private fun Track.ratingForUpdate(
        didReadChapter: Boolean,
        remoteEntry: MangaBakaLibraryEntry?,
    ): Int? = if (didReadChapter && remoteEntry != null) {
        remoteEntry.rating?.coerceIn(0, 100)
    } else {
        score.toInt().coerceIn(0, 100).takeIf { it > 0 }
    }

    private fun Track.startDateForUpdate(
        didReadChapter: Boolean,
        remoteEntry: MangaBakaLibraryEntry?,
    ): String? = if (didReadChapter && remoteEntry != null) {
        remoteEntry.startDate ?: started_reading_date.takeIf { it > 0 }?.toLocalDateString()
    } else {
        started_reading_date.takeIf { it > 0 }?.toLocalDateString()
    }

    private fun Track.finishDateForUpdate(
        didReadChapter: Boolean,
        remoteEntry: MangaBakaLibraryEntry?,
        progress: Double,
    ): String? = when {
        !didReadChapter || remoteEntry == null ->
            finished_reading_date.takeIf { it > 0 }?.toLocalDateString()
        remoteEntry.finishDate != null -> remoteEntry.finishDate
        remoteEntry.state == "completed" || completesEntry(progress) ->
            finished_reading_date.takeIf { it > 0 }?.toLocalDateString() ?: LocalDate.now().toString()
        else -> null
    }

    private fun Track.completesEntry(progress: Double): Boolean =
        total_chapters > 0 && progress.toLong() == total_chapters

    private suspend fun getLibraryEntry(id: Long): MangaBakaLibraryEntry =
        with(json) {
            authClient.newCall(GET("$LIBRARY/$id")).awaitSuccess().parseAs<MangaBakaLibraryResult>().data
        }

    suspend fun find(track: Track): Track? = withIOContext {
        try {
            val entry = getLibraryEntry(track.remote_id)
            val item = with(json) { client.newCall(GET("$API/v1/series/${track.remote_id}")).awaitSuccess().parseAs<MangaBakaItemResult>().data }
            Track.create(trackerId).apply {
                remote_id = track.remote_id
                title = item.bestTitle()
                status = entry.state.toTrackStatus()
                score = entry.rating?.toDouble() ?: 0.0
                last_chapter_read = entry.progressChapter ?: 0.0
                total_chapters = item.finalChapter
                private = entry.isPrivate
                started_reading_date = entry.startDate.toLocalEpoch()
                finished_reading_date = entry.finishDate.toLocalEpoch()
            }
        } catch (e: HttpException) {
            if (e.code == 404) null else throw e
        }
    }
    suspend fun search(query: String): List<TrackSearch> = withIOContext {
        val uri = "$API/v1/series/search".toUri().buildUpon().appendQueryParameter("q", query).appendQueryParameter("type_not", "novel").build()
        with(json) { client.newCall(GET(uri.toString())).awaitSuccess().parseAs<MangaBakaSearchResult>().data.map(::toSearch) }
    }
    suspend fun searchById(id: Long): TrackSearch? = withIOContext {
        try {
            with(json) { client.newCall(GET("$API/v1/series/$id")).awaitSuccess().parseAs<MangaBakaItemResult>().data.let(::toSearch) }
        } catch (e: HttpException) {
            if (e.code == 404) null else throw e
        }
    }
    private fun toSearch(item: MangaBakaItem) = TrackSearch.create(trackerId).apply {
        remote_id = item.id
        title = item.bestTitle()
        summary = item.description.orEmpty()
        // Round the API's unrounded average so the UI shows at most two decimals.
        score = item.rating?.let { round(it * 100.0) / 100.0 } ?: -1.0
        total_chapters = item.finalChapter
        cover_url = item.cover?.x250?.x1.orEmpty()
        tracking_url = "$BASE/${item.id}"
        start_date = item.published?.startDate.orEmpty()
        publishing_status = item.status
        publishing_type = item.type.replaceFirstChar(Char::uppercase)
        authors = item.authors.orEmpty()
        artists = item.artists.orEmpty()
    }
    suspend fun delete(id: Long) {
        authClient.newCall(DELETE("$LIBRARY/$id")).awaitSuccess().close()
    }
    suspend fun profile(): MangaBakaUserProfile = withIOContext { with(json) { authClient.newCall(GET("$API/v1/my/profile")).awaitSuccess().parseAs<MangaBakaUserProfileResponse>().data } }
    suspend fun exchange(code: String, verifier: String): MangaBakaOAuth = withIOContext {
        val form = FormBody.Builder().add("client_id", CLIENT_ID).add("code", code).add("code_verifier", verifier)
            .add("code_challenge_method", "S256").add("grant_type", "authorization_code").add("redirect_uri", REDIRECT).add("scope", SCOPES).build()
        with(json) { client.newCall(POST("$OAUTH/token", body = form)).awaitSuccess().parseAs<MangaBakaOAuth>() }.withAbsoluteExpiry()
    }

    private fun Long.toLocalDateString() = java.time.Instant.ofEpochMilli(this).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    private fun String?.toLocalEpoch(): Long = this?.substringBefore('T')?.let { LocalDate.parse(it).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() } ?: 0L
    private fun String.toTrackStatus() = when (this) {
        "reading" -> 1L
        "completed" -> 2L
        "paused" -> 3L
        "dropped" -> 4L
        "plan_to_read" -> 5L
        "rereading" -> 6L
        "considering" -> 7L
        else -> 5L
    }
    private fun Long.toApiState() = when (this) {
        1L -> "reading"
        2L -> "completed"
        3L -> "paused"
        4L -> "dropped"
        5L -> "plan_to_read"
        6L -> "rereading"
        7L -> "considering"
        else -> "plan_to_read"
    }
    companion object {
        private const val BASE = "https://mangabaka.org"
        private const val API = "https://api.mangabaka.org"
        private const val LIBRARY = "$API/v1/my/library"
        private const val OAUTH = "$BASE/auth/oauth2"
        private const val CLIENT_ID = "zEZYMHXLWsLsafgbvJHXqzGvqQNOdkpo"
        private const val REDIRECT = "mihon://mangabaka-auth"
        private const val SCOPES = "library.read library.write offline_access openid"
        private const val PENDING_TTL_MS = 10 * 60 * 1000L
        private val trackPreferences: TrackPreferences by injectLazy()

        // Pending PKCE flows are persisted so they survive process death, and keyed by state so a
        // second sign-in attempt cannot invalidate the first one.
        private fun readPending(): MutableMap<String, Pair<String, Long>> = runCatching {
            trackPreferences.mangabakaOAuthPending.get()
                .split(';')
                .filter { it.isNotBlank() }
                .mapNotNull { entry ->
                    val parts = entry.split(':')
                    if (parts.size != 3) return@mapNotNull null
                    val createdAt = parts[2].toLongOrNull() ?: return@mapNotNull null
                    parts[0].takeIf { it.isNotBlank() }?.let { it to (parts[1] to createdAt) }
                }
                .toMap()
                .toMutableMap()
        }.getOrDefault(mutableMapOf<String, Pair<String, Long>>())

        private fun writePending(pending: Map<String, Pair<String, Long>>) {
            trackPreferences.mangabakaOAuthPending.set(
                pending.entries.joinToString(";") { (state, value) -> "$state:${value.first}:${value.second}" },
            )
        }

        @Synchronized
        fun authUrl(): Uri {
            val random = ByteArray(32).also(SecureRandom()::nextBytes)
            val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(random)
            val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
            val state = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))
            val now = System.currentTimeMillis()
            val pending = readPending()
            pending.entries.removeAll { now - it.value.second > PENDING_TTL_MS }
            pending[state] = verifier to now
            writePending(pending)
            return "$OAUTH/authorize".toUri().buildUpon().appendQueryParameter("client_id", CLIENT_ID).appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("response_type", "code").appendQueryParameter("scope", SCOPES)
                .appendQueryParameter("redirect_uri", REDIRECT).appendQueryParameter("state", state).build()
        }

        @Synchronized
        fun consumeVerifier(state: String): String? {
            val pending = readPending()
            val entry = pending.remove(state) ?: return null
            writePending(pending)
            return entry.first.takeIf { System.currentTimeMillis() - entry.second <= PENDING_TTL_MS }
        }

        fun refreshTokenRequest(token: String) = POST("$OAUTH/token", body = FormBody.Builder().add("grant_type", "refresh_token").add("client_id", CLIENT_ID).add("refresh_token", token).add("redirect_uri", REDIRECT).build())
    }
}
// KMK <--
