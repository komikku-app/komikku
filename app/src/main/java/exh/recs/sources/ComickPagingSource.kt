package exh.recs.sources

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.comick.toHid
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.sy.SYMR

// KMK -->
/**
 * Recommendations from the ComicK catalogue.
 *
 * Uses the ComicK HID of the attached tracker entry when available, otherwise
 * searches the catalogue by the manga title.
 */
internal class ComickPagingSource(manga: Manga) : TrackerRecommendationPagingSource(
    "https://api.comick.dev/",
    manga,
) {
    override val name: String
        get() = "ComicK"

    override val category: StringResource
        get() = SYMR.strings.community_recommendations

    override val associatedTrackerId: Long
        get() = trackerManager.comick.id

    private val headers by lazy {
        Headers.Builder()
            .add("User-Agent", "Komikku/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .add("Accept", "application/json")
            .build()
    }

    override suspend fun getRecsById(id: String): List<SManga> {
        val hid = id.toLongOrNull()
            ?.let { runCatching { it.toHid() }.getOrNull() }
            ?: return emptyList()
        return try {
            getRecommendations(hid)
        } catch (e: HttpException) {
            // The title may have been merged or removed on ComicK
            if (e.code == 404) getRecsBySearch(manga.ogTitle) else throw e
        }
    }

    override suspend fun getRecsBySearch(search: String): List<SManga> {
        // ComicK requires a search term of at least two characters
        if (search.length < 2) return emptyList()

        val url = endpoint.toHttpUrl()
            .newBuilder()
            .addPathSegment("v1.0")
            .addPathSegment("search")
            .addQueryParameter("q", search.take(100))
            .addQueryParameter("limit", "1")
            .addQueryParameter("media_type", "manga")
            .build()

        val results = with(json) {
            client.newCall(GET(url, headers)).awaitSuccess()
                .parseAs<List<ComickSearchItem>>()
        }
        val hid = results.firstOrNull()?.hid ?: return emptyList()
        return getRecommendations(hid)
    }

    private suspend fun getRecommendations(hid: String): List<SManga> {
        val url = endpoint.toHttpUrl()
            .newBuilder()
            .addPathSegment("comic")
            .addPathSegment(hid)
            .addPathSegment("recommendations")
            .build()

        val recommendations = with(json) {
            client.newCall(GET(url, headers)).awaitSuccess()
                .parseAs<List<ComickRecommendation>>()
        }
        return recommendations.mapNotNull { it.relates.toSManga() }
    }
}

@Serializable
private data class ComickSearchItem(
    val hid: String,
)

@Serializable
private data class ComickRecommendation(
    val relates: ComickRecommendationRelates,
)

@Serializable
private data class ComickRecommendationRelates(
    val slug: String,
    val title: String,
    @SerialName("md_covers") val mdCovers: List<ComickCover>? = null,
) {
    fun toSManga(): SManga? {
        if (slug.isBlank()) return null
        return SManga(
            title = title,
            url = "https://comick.dev/comic/$slug",
            thumbnail_url = mdCovers.orEmpty().firstOrNull()?.let { "$COMICK_IMAGE_URL/${it.b2key}" },
            initialized = true,
        )
    }
}

@Serializable
private data class ComickCover(
    val b2key: String,
)

private const val COMICK_IMAGE_URL = "https://meo.comick.pictures"
// KMK <--
