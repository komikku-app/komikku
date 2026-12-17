package tachiyomi.domain.chapter.model

import kotlinx.serialization.json.JsonObject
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
    val isRecognizedNumber: Boolean
        get() = chapterNumber >= 0f

    // KMK -->
    /**
     * Whether this chapter is an extra/bonus/half chapter that tracker sync should leave alone.
     * Fractional markers from [tachiyomi.domain.chapter.service.ChapterRecognition] (0.96–0.99)
     * and names containing extra/bonus markers count as extras; a plain fractional chapter number
     * such as 5.5 stays a legitimate installment.
     */
    val isExtraOrBonus: Boolean
        get() {
            if (!isRecognizedNumber) return false
            if (EXTRA_CHAPTER_NAME.containsMatchIn(name)) return true
            val fractional = chapterNumber - chapterNumber.toInt()
            if (fractional == 0.0) return false
            return fractional >= 0.95
        }
    // KMK <--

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

        // KMK -->
        private val EXTRA_CHAPTER_NAME = Regex("""(?i)\b(?:extra|bonus|omake|special|interlude|side\s+story)\b""")
        // KMK <--
    }
}
