package exh.recs.sources

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaItem
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaSearchResult
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.sy.SYMR

// KMK -->
/**
 * Similar titles from MangaBaka.
 *
 * Uses the MangaBaka series id of the attached tracker entry when available,
 * otherwise searches the catalogue by the manga title.
 */
internal class MangaBakaPagingSource(manga: Manga) : TrackerRecommendationPagingSource(
    "https://api.mangabaka.org/",
    manga,
) {
    override val name: String
        get() = "MangaBaka"

    override val category: StringResource
        get() = SYMR.strings.similar_titles

    override val associatedTrackerId: Long
        get() = trackerManager.mangaBaka.id

    override suspend fun getRecsById(id: String): List<SManga> {
        val seriesId = id.toLongOrNull() ?: return emptyList()
        return try {
            getSimilar(seriesId)
        } catch (e: HttpException) {
            // The series may have been merged or removed on MangaBaka
            if (e.code == 404) getRecsBySearch(manga.ogTitle) else throw e
        }
    }

    override suspend fun getRecsBySearch(search: String): List<SManga> {
        val seriesId = searchSeriesId(search) ?: return emptyList()
        return getSimilar(seriesId)
    }

    private suspend fun searchSeriesId(search: String): Long? {
        val url = endpoint.toHttpUrl()
            .newBuilder()
            .addPathSegment("v1")
            .addPathSegment("series")
            .addPathSegment("search")
            .addQueryParameter("q", search)
            .addQueryParameter("type_not", "novel")
            .build()

        val results = with(json) {
            client.newCall(GET(url)).awaitSuccess()
                .parseAs<MangaBakaSearchResult>()
        }
        return results.data.firstOrNull()?.id
    }

    private suspend fun getSimilar(seriesId: Long): List<SManga> {
        val url = endpoint.toHttpUrl()
            .newBuilder()
            .addPathSegment("v1")
            .addPathSegment("series")
            .addPathSegment(seriesId.toString())
            .addPathSegment("similar")
            .addQueryParameter("limit", "20")
            .build()

        val results = with(json) {
            client.newCall(GET(url)).awaitSuccess()
                .parseAs<MangaBakaSimilarResult>()
        }
        return results.data
            .map { it.series }
            .filterNot { it.type.equals("novel", ignoreCase = true) }
            .map { it.toSManga() }
    }

    private fun MangaBakaItem.toSManga(): SManga = SManga(
        title = bestTitle(),
        url = "https://mangabaka.org/$id",
        thumbnail_url = cover?.x250?.x1,
        initialized = true,
    )
}

@Serializable
private data class MangaBakaSimilarResult(
    val data: List<MangaBakaSimilarItem>,
)

@Serializable
private data class MangaBakaSimilarItem(
    val series: MangaBakaItem,
)
// KMK <--
