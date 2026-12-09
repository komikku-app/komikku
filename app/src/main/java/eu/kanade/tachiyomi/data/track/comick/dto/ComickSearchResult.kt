package eu.kanade.tachiyomi.data.track.comick.dto

import eu.kanade.tachiyomi.data.track.comick.asHidToLong
import eu.kanade.tachiyomi.data.track.comick.toHid
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// KMK -->
@Serializable
data class ComickSearchResult(val data: List<ComickSearchItem>)

@Serializable
data class ComickTitleLookupResult(val data: ComickSearchItem)

@Serializable
data class ComickSearchItem(
    val hid: String,
    val title: String,
    val year: Int? = null,
    val description: String? = null,
    val status: Int? = null,
    @SerialName("total_units") val totalUnits: Int? = null,
    @SerialName("bayesian_rating") val bayesianRating: Double? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    val country: String? = null,
    val url: String,
) {
    fun toTrackSearch(trackerId: Long): TrackSearch = TrackSearch.create(trackerId).apply {
        val remoteId = hid.asHidToLong()
        remote_id = remoteId
        title = this@ComickSearchItem.title
        tracking_url = "https://comick.dev/comic/${remoteId.toHid()}"
        summary = description.orEmpty()
        start_date = year?.toString().orEmpty()
        score = bayesianRating ?: -1.0
        cover_url = coverUrl.orEmpty()
        // KMK --> Only completed manga have an authoritative final chapter total.
        total_chapters = if (this@ComickSearchItem.status == 2) totalUnits?.toLong() ?: 0L else 0L
        // KMK <--
        publishing_status = when (this@ComickSearchItem.status) {
            null -> ""
            1 -> "Ongoing"
            2 -> "Completed"
            3 -> "Cancelled"
            4 -> "Hiatus"
            else -> ""
        }
        publishing_type = when (country) {
            "kr" -> "Manhwa"
            "cn" -> "Manhua"
            "fr" -> "Manfra"
            else -> "Manga"
        }
    }
}
// KMK <--
