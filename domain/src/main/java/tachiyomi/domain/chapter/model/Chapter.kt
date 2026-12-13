package tachiyomi.domain.chapter.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import mihon.core.common.extensions.EMPTY

data class Chapter(
    val id: Long,
    val mangaId: Long,
    val read: Boolean,
    val bookmark: Boolean,
    val lastPageRead: Long,
    val dateFetch: Long,
    val sourceOrder: Long,
    val url: String,
    val name: String,
    val dateUpload: Long,
    val chapterNumber: Double,
    val scanlator: String?,
    val lastModifiedAt: Long,
    val version: Long,
    val memo: JsonObject,
) {
    // KMK -->
    val customName: String?
        get() = (memo["nessuChapterName"] as? JsonPrimitive)?.content
    val customNumber: Double?
        get() = (memo["nessuChapterNumber"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }
    val displayName: String
        get() = customName ?: name
    val readingNumber: Double
        get() = customNumber ?: chapterNumber

    fun withCustomMetadata(name: String?, number: Double?): JsonObject = JsonObject(
        memo.toMutableMap().apply {
            remove("nessuChapterName")
            remove("nessuChapterNumber")
            name?.let { put("nessuChapterName", JsonPrimitive(it)) }
            number?.let { put("nessuChapterNumber", JsonPrimitive(it)) }
        },
    )
    // KMK <--

    val isRecognizedNumber: Boolean
        get() = chapterNumber >= 0f

    fun copyFrom(other: Chapter): Chapter {
        return copy(
            name = other.name,
            url = other.url,
            dateUpload = other.dateUpload,
            chapterNumber = other.chapterNumber,
            scanlator = other.scanlator?.ifBlank { null },
        )
    }

    companion object {
        fun create() = Chapter(
            id = -1,
            mangaId = -1,
            read = false,
            bookmark = false,
            lastPageRead = 0,
            dateFetch = 0,
            sourceOrder = 0,
            url = "",
            name = "",
            dateUpload = -1,
            chapterNumber = -1.0,
            scanlator = null,
            lastModifiedAt = 0,
            version = 1,
            memo = JsonObject.EMPTY,
        )
    }
}
