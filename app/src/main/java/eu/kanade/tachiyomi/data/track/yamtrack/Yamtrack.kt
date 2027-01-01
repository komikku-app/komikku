package eu.kanade.tachiyomi.data.track.yamtrack

import android.app.Application
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.data.track.yamtrack.dto.applyDetail
import eu.kanade.tachiyomi.data.track.yamtrack.dto.copyToTrack
import eu.kanade.tachiyomi.data.track.yamtrack.dto.resolveTotalChapters
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.track.interactor.DeleteTrack
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import tachiyomi.domain.track.model.Track as DomainTrack

class Yamtrack(id: Long) : BaseTracker(id, "Yamtrack"), DeletableTracker {

    override val supportsReadingDates: Boolean = true

    companion object {
        const val PLANNING = 1L
        const val READING = 2L
        const val COMPLETED = 3L
        const val PAUSED = 4L
        const val DROPPED = 5L

        const val SOURCE_MANUAL = "manual"

        private const val MAX_COVER_URL_LENGTH = 200

        // Yamtrack types every media item; we support the two that fit a manga reader.
        // The detail/PATCH/DELETE URLs include the media_type as a path segment, so we
        // carry it through tracking URLs and API calls.
        const val MEDIA_TYPE_MANGA = "manga"
        const val MEDIA_TYPE_COMIC = "comic"
        val SUPPORTED_MEDIA_TYPES = listOf(MEDIA_TYPE_MANGA, MEDIA_TYPE_COMIC)

        // Yamtrack's API represents statuses as integers (0-4); see MEDIA_STATUS_MAP in api/helpers.py.
        private const val API_STATUS_PLANNING = 0
        private const val API_STATUS_IN_PROGRESS = 1
        private const val API_STATUS_PAUSED = 2
        private const val API_STATUS_COMPLETED = 3
        private const val API_STATUS_DROPPED = 4

        private val SCORE_LIST = (0..10)
            .flatMap { decimal ->
                when (decimal) {
                    10 -> listOf("10.0")
                    else -> (0..9).map { fraction -> "$decimal.$fraction" }
                }
            }
            .toImmutableList()

        fun statusToApi(status: Long): Int = when (status) {
            PLANNING -> API_STATUS_PLANNING
            READING -> API_STATUS_IN_PROGRESS
            COMPLETED -> API_STATUS_COMPLETED
            PAUSED -> API_STATUS_PAUSED
            DROPPED -> API_STATUS_DROPPED
            else -> API_STATUS_PLANNING
        }

        fun statusFromApi(status: Int?): Long = when (status) {
            API_STATUS_PLANNING -> PLANNING
            API_STATUS_IN_PROGRESS -> READING
            API_STATUS_COMPLETED -> COMPLETED
            API_STATUS_PAUSED -> PAUSED
            API_STATUS_DROPPED -> DROPPED
            else -> PLANNING
        }

        fun buildRemoteId(source: String, mediaId: String): Long {
            // Track.remote_id is a Long, but Yamtrack identifies entries by (source, media_id).
            // We derive a stable non-negative Long from the pair so it can be used as a key.
            val hash = "$source:$mediaId".hashCode().toLong()
            return hash and 0x7fffffffffffffffL
        }

        fun buildTrackingUrl(
            baseUrl: String,
            source: String,
            mediaType: String,
            mediaId: String,
            title: String? = null,
        ): String {
            val base = baseUrl.trimEnd('/')
            val sourceSeg = encodeSegment(source)
            val typeSeg = encodeSegment(mediaType.ifBlank { MEDIA_TYPE_MANGA })
            val idSeg = encodeSegment(mediaId)
            // The page needs a title segment but ignores its value, and titles without latin
            // characters have no slug.
            val slug = title?.let { slugify(it) }.orEmpty().ifEmpty { idSeg }
            return "$base/details/$sourceSeg/$typeSeg/$idSeg/$slug"
        }

        /**
         * Parses a Yamtrack tracking URL of the form
         * `{base}/details/{source}/{mediaType}/{mediaId}[/{slug}]` and returns the decoded
         * `(source, mediaType, mediaId)`.
         */
        fun parseTrackingUrl(url: String): Triple<String, String, String>? {
            if (url.isBlank()) return null
            val match = Regex("""/details/([^/]+)/([^/]+)/([^/?#]+)""").find(url) ?: return null
            return Triple(
                decodeSegment(match.groupValues[1]),
                decodeSegment(match.groupValues[2]),
                decodeSegment(match.groupValues[3]),
            )
        }

        private fun encodeSegment(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

        private fun decodeSegment(value: String): String =
            URLDecoder.decode(value, Charsets.UTF_8)

        private fun slugify(title: String): String {
            // Approximate Django's slugify (Yamtrack is a Django app): strip diacritics,
            // lowercase, keep [a-z0-9], collapse whitespace/hyphens to single '-'.
            val normalized = Normalizer.normalize(title, Normalizer.Form.NFD)
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            return normalized
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9\\s-]"), "")
                .replace(Regex("[\\s-]+"), "-")
                .trim('-')
        }

        /**
         * Yamtrack stores dates as instants. A bare date is read as midnight in the server's
         * time zone and returned in UTC, which can be the previous day, so exchange exact instants.
         */
        fun formatDate(epochMillis: Long): String? {
            if (epochMillis <= 0L) return null
            return Instant.ofEpochMilli(epochMillis).truncatedTo(ChronoUnit.SECONDS).toString()
        }

        fun parseDate(value: String?): Long {
            if (value == null) return 0L
            return runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrDefault(0L)
        }

        /** Yamtrack rejects the whole entry if the cover isn't a web URL it can store. */
        fun usableCoverUrl(url: String?): String? =
            url?.takeIf { it.length <= MAX_COVER_URL_LENGTH && it.toHttpUrlOrNull() != null }

        private fun isUuid(value: String): Boolean = runCatching { UUID.fromString(value) }.isSuccess
    }

    private val interceptor by lazy { YamtrackInterceptor(this) }

    private val api by lazy { YamtrackApi(this, client, interceptor) }

    private val getManga: GetManga by injectLazy()

    private val deleteTrack: DeleteTrack by injectLazy()

    override fun getLogo(): Int = R.drawable.brand_yamtrack

    override fun getStatusList(): List<Long> = listOf(PLANNING, READING, PAUSED, COMPLETED, DROPPED)

    override fun getStatus(status: Long): StringResource? = when (status) {
        PLANNING -> MR.strings.plan_to_read
        READING -> MR.strings.reading
        PAUSED -> MR.strings.paused
        COMPLETED -> MR.strings.completed
        DROPPED -> MR.strings.dropped
        else -> null
    }

    override fun getReadingStatus(): Long = READING

    override fun getRereadingStatus(): Long = -1

    override fun getCompletionStatus(): Long = COMPLETED

    override fun getScoreList(): ImmutableList<String> = SCORE_LIST

    override fun indexToScore(index: Int): Double = SCORE_LIST[index].toDouble()

    override fun displayScore(track: DomainTrack): String {
        return if (track.score > 0.0) "%.1f".format(track.score) else "-"
    }

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        if (track.status != COMPLETED && didReadChapter) {
            track.status = if (track.total_chapters > 0L &&
                track.last_chapter_read.toLong() == track.total_chapters
            ) {
                COMPLETED
            } else {
                READING
            }
        }
        val (source, mediaType, mediaId) = parseTrackingUrl(track.tracking_url) ?: return track
        api.updateMedia(track, mediaType, source, mediaId)
        return track
    }

    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        val (source, mediaType, mediaId) = parseTrackingUrl(track.tracking_url)
            ?: throw IllegalStateException("Invalid Yamtrack tracking URL: ${track.tracking_url}")

        // A new manual entry has no id on the server yet, and looking it up is a server error.
        // Any other failure has to stop here: Yamtrack allows tracking the same media twice, so
        // adding it without knowing would duplicate an existing entry.
        val existing = if (source == SOURCE_MANUAL && !isUuid(mediaId)) {
            null
        } else {
            api.getMediaItem(mediaType, source, mediaId)
        }
        // Yamtrack's GET endpoint returns 200 with provider metadata even when the user hasn't
        // tracked the item yet; `tracked` tells us whether it's actually in their library.
        return if (existing?.tracked == true) {
            existing.copyToTrack(track)
            track
        } else {
            track.total_chapters = resolveTotalChapters(existing?.maxProgress)
            // Search results carry the provider's score, which isn't the user's rating.
            track.score = 0.0
            if (track.status == 0L) {
                track.status = if (hasReadChapters) READING else PLANNING
            }
            // For manual entries Yamtrack accepts an `image` URL; provider-sourced entries
            // pull their cover from the upstream provider regardless of what we send.
            val cover = if (source == SOURCE_MANUAL) {
                usableCoverUrl(getManga.await(track.manga_id)?.thumbnailUrl)
            } else {
                null
            }
            val created = api.addMedia(track, mediaType, source, mediaId, track.title, cover)
            // Manual entries get a UUID assigned by Yamtrack (Item.generate_manual_id());
            // the search-query-derived tracking_url won't match it, so subsequent
            // GET/PATCH/DELETE would 404. Rewrite tracking_url + remote_id with the
            // server-assigned media_id so the entry stays addressable.
            val assignedMediaId = created?.item?.mediaId
            if (source == SOURCE_MANUAL && !assignedMediaId.isNullOrBlank() && assignedMediaId != mediaId) {
                track.tracking_url = buildTrackingUrl(
                    getBaseUrl().trimEnd('/'),
                    source,
                    mediaType,
                    assignedMediaId,
                    track.title,
                )
                track.remote_id = buildRemoteId(source, assignedMediaId)
            }
            track
        }
    }

    override suspend fun search(query: String): List<TrackSearch> {
        if (query.isBlank()) return emptyList()
        val baseUrl = getBaseUrl().trimEnd('/')
        val remoteResults = api.search(query)

        // Always offer a "manual entry" option so the user can track items that don't appear
        // in Yamtrack's upstream providers (matches Yamtrack's own `source=manual` flow).
        val manualEntry = TrackSearch.create(id).apply {
            remote_id = buildRemoteId(SOURCE_MANUAL, query)
            title = query
            cover_url = ""
            summary = ""
            tracking_url = buildTrackingUrl(baseUrl, SOURCE_MANUAL, MEDIA_TYPE_MANGA, query, query)
            publishing_type = "Manual entry"
        }
        return remoteResults + manualEntry
    }

    /**
     * Streams enriched [TrackSearch] entries by hitting Yamtrack's media-detail endpoint
     * for each search hit in parallel and merging in synopsis/score/format/start_date.
     * Each item is mutated in place (so the caller can match by `remote_id`) and emitted
     * as soon as its detail call returns.
     */
    fun enrichSearchResults(items: List<TrackSearch>): Flow<TrackSearch> = channelFlow {
        items.forEach { item ->
            launch {
                val (source, mediaType, mediaId) = parseTrackingUrl(item.tracking_url) ?: return@launch
                if (source == SOURCE_MANUAL) return@launch
                val detail = try {
                    api.getMediaItem(mediaType, source, mediaId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch
                }
                item.applyDetail(detail)
                send(item)
            }
        }
    }

    override suspend fun refresh(track: Track): Track {
        val (source, mediaType, mediaId) = parseTrackingUrl(track.tracking_url) ?: return track
        val remote = api.getMediaItem(mediaType, source, mediaId)
        if (!remote.tracked) {
            // The user removed this entry from Yamtrack's web UI (or elsewhere) — keep
            // komikku in sync by dropping the local track. We throw a sentinel exception
            // so RefreshTracks short-circuits and doesn't re-insert the stale row.
            deleteTrack.await(track.manga_id, this.id)
            throw YamtrackEntryRemovedException()
        }
        remote.copyToTrack(track)
        return track
    }

    override suspend fun delete(track: DomainTrack) {
        api.deleteMedia(track)
    }

    override suspend fun login(username: String, password: String) {
        val baseUrl = normalizeBaseUrl(username)
        val token = password.trim()
        if (baseUrl.isEmpty() || token.isEmpty()) {
            throw IllegalArgumentException("Host URL and API token are required")
        }
        try {
            api.verifyCredentials(baseUrl, token)
        } catch (e: YamtrackApiException) {
            if (e.code != YamtrackApi.HTTP_NOT_FOUND) throw e
            throw IOException(Injekt.get<Application>().stringResource(KMR.strings.yamtrack_api_not_available), e)
        }
        saveCredentials(baseUrl, token)
    }

    fun getBaseUrl(): String = getUsername()

    fun getApiToken(): String = getPassword()

    private fun normalizeBaseUrl(input: String): String {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    override fun hasNotStartedReading(status: Long): Boolean = status == PLANNING
}

/**
 * Thrown by [Yamtrack.refresh] when the remote entry has been untracked by the user.
 * The local track is already deleted by the time this is raised — callers should treat
 * it as a successful sync, not a failure.
 */
class YamtrackEntryRemovedException : IOException("Yamtrack entry was removed remotely")
