package tachiyomi.domain.track.model

import java.io.Serializable

data class Track(
    val id: Long,
    val mangaId: Long,
    val trackerId: Long,
    val remoteId: Long,
    val libraryId: Long?,
    val title: String,
    val lastChapterRead: Double,
    val totalChapters: Long,
    val status: Long,
    val score: Double,
    val remoteUrl: String,
    val startDate: Long,
    val finishDate: Long,
    val private: Boolean,
) : Serializable {

    // KMK -->
    /**
     * Whether this stored track is still the entry that [track] was read from or registered as.
     *
     * An entry that replaced another one has its own row, but the rest is needed too: a track that was just registered
     * doesn't know its row yet (-1), and the ID of a removed row can be used again. The URL only counts without a remote
     * ID, which MangaDex, Kavita and Komga never set.
     */
    fun isSameEntryAs(track: Track): Boolean {
        return mangaId == track.mangaId &&
            trackerId == track.trackerId &&
            remoteId == track.remoteId &&
            (remoteId != 0L || remoteUrl == track.remoteUrl) &&
            (track.id == -1L || id == track.id)
    }
    // KMK <--
}
