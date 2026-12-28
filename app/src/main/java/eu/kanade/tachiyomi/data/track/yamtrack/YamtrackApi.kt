package eu.kanade.tachiyomi.data.track.yamtrack

import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.data.track.yamtrack.dto.YTCreateResponse
import eu.kanade.tachiyomi.data.track.yamtrack.dto.YTMediaItem
import eu.kanade.tachiyomi.data.track.yamtrack.dto.YTSearchItem
import eu.kanade.tachiyomi.data.track.yamtrack.dto.YTSearchResponse
import eu.kanade.tachiyomi.data.track.yamtrack.dto.toTrackSearch
import eu.kanade.tachiyomi.network.DELETE
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.PATCH
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.jsonMime
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.net.URLEncoder
import tachiyomi.domain.track.model.Track as DomainTrack

class YamtrackApi(
    private val yamtrack: Yamtrack,
    private val baseClient: OkHttpClient,
    interceptor: YamtrackInterceptor,
) {
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = false
    }

    private val authClient by lazy {
        baseClient.newBuilder()
            .addInterceptor(interceptor)
            .build()
    }

    private fun apiUrl(path: String): String {
        val base = yamtrack.getBaseUrl().trimEnd('/')
        return "$base/api/v1$path"
    }

    private fun mediaPath(mediaType: String, source: String, mediaId: String): String =
        "/media/${encodeSegment(mediaType)}/${encodeSegment(source)}/${encodeSegment(mediaId)}/"

    private fun mediaTypeCollectionPath(mediaType: String): String =
        "/media/${encodeSegment(mediaType)}/"

    suspend fun verifyCredentials(baseUrl: String, token: String) {
        val url = "${baseUrl.trimEnd('/')}/api/v1/media/manga/?limit=1"
        val authedClient = baseClient.newBuilder()
            .addInterceptor { chain ->
                val authed = YamtrackInterceptor.applyAuthHeaders(chain.request().newBuilder(), token).build()
                chain.proceed(authed)
            }
            .build()
        authedClient.newCall(GET(url)).awaitYamtrack().close()
    }

    suspend fun search(query: String): List<TrackSearch> = coroutineScope {
        val baseUrl = yamtrack.getBaseUrl().trimEnd('/')
        // Yamtrack's /api/v1/search/{media_type}/ endpoint is scoped to a single media type,
        // so we fan out across the supported types (manga + comic) and merge the results.
        val results = Yamtrack.SUPPORTED_MEDIA_TYPES
            .map { type -> async { searchByMediaType(type, query) } }
            .awaitAll()

        // One type failing (e.g. no ComicVine key configured) must not hide the other's results.
        // If everything failed, only a provider outage is worth ignoring: anything else (bad token,
        // API disabled, no connection) would make every other action fail too.
        if (results.all { it.isFailure }) {
            results.mapNotNull { it.exceptionOrNull() }
                .firstOrNull { (it as? YamtrackApiException)?.code != HTTP_BAD_GATEWAY }
                ?.let { throw it }
        }

        results
            .flatMap { it.getOrDefault(emptyList()) }
            .map { it.toTrackSearch(yamtrack.id, baseUrl) }
    }

    private suspend fun searchByMediaType(mediaType: String, query: String): Result<List<YTSearchItem>> {
        return try {
            val url = apiUrl("/search/${encodeSegment(mediaType)}/").toHttpUrl().newBuilder()
                .addQueryParameter("search", query)
                .addQueryParameter("limit", "20")
                .build()

            val response = with(json) {
                authClient.newCall(GET(url.toString()))
                    .awaitYamtrack()
                    .parseAs<YTSearchResponse>()
            }
            Result.success(response.results.filter { it.mediaId.isNotBlank() && it.source.isNotBlank() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getMediaItem(mediaType: String, source: String, mediaId: String): YTMediaItem {
        return with(json) {
            authClient.newCall(GET(apiUrl(mediaPath(mediaType, source, mediaId))))
                .awaitYamtrack()
                .parseAs<YTMediaItem>()
        }
    }

    suspend fun addMedia(
        track: Track,
        mediaType: String,
        source: String,
        mediaId: String,
        title: String? = null,
        imageUrl: String? = null,
    ): YTCreateResponse? {
        val body = buildJsonObject {
            put("source", source)
            if (source == Yamtrack.SOURCE_MANUAL) {
                if (!title.isNullOrBlank()) {
                    put("title", title)
                }
                if (!imageUrl.isNullOrBlank()) {
                    put("image", imageUrl)
                }
            } else {
                put("media_id", mediaId)
            }
            putTrackingFields(track)
        }
        val response = authClient.newCall(
            POST(
                url = apiUrl(mediaTypeCollectionPath(mediaType)),
                body = body.toString().toRequestBody(jsonMime),
            ),
        ).awaitYamtrack()
        return try {
            with(json) { response.parseAs<YTCreateResponse>() }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun updateMedia(track: Track, mediaType: String, source: String, mediaId: String) {
        val body = buildJsonObject {
            putTrackingFields(track)
        }
        authClient.newCall(
            PATCH(
                url = apiUrl(mediaPath(mediaType, source, mediaId)),
                body = body.toString().toRequestBody(jsonMime),
            ),
        ).awaitYamtrack().close()
    }

    private fun JsonObjectBuilder.putTrackingFields(track: Track) {
        put("status", Yamtrack.statusToApi(track.status))
        put("progress", track.last_chapter_read.toInt())
        // Yamtrack keeps omitted fields as they are, so cleared values have to be sent as null.
        if (track.score > 0.0) put("score", track.score) else put("score", JsonNull)
        put("start_date", Yamtrack.formatDate(track.started_reading_date))
        put("end_date", Yamtrack.formatDate(track.finished_reading_date))
    }

    suspend fun deleteMedia(track: DomainTrack) {
        val (source, mediaType, mediaId) = Yamtrack.parseTrackingUrl(track.remoteUrl) ?: return
        try {
            authClient.newCall(
                DELETE(url = apiUrl(mediaPath(mediaType, source, mediaId))),
            ).awaitYamtrack().close()
        } catch (e: YamtrackApiException) {
            // 404 means the entry was already removed on Yamtrack (e.g. user deleted it
            // from the web UI). Treat as success so komikku still drops the local link.
            if (e.code != HTTP_NOT_FOUND || e.isApiDisabled) throw e
        }
    }

    /** Like `awaitSuccess`, but failures carry the reason Yamtrack gives in the response body. */
    private suspend fun Call.awaitYamtrack(): Response {
        val response = await()
        if (response.isSuccessful) return response
        throw response.use { YamtrackApiException.from(it.code, it.body.string()) }
    }

    companion object {
        const val HTTP_NOT_FOUND = 404
        private const val HTTP_BAD_GATEWAY = 502

        private fun encodeSegment(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
    }
}
