package tachiyomi.domain.libraryUpdateError.model

data class LibraryUpdateErrorWithRelations(
    val mangaId: Long,
    val mangaTitle: String,
    val mangaSource: Long,
    val favorite: Boolean,
    val mangaThumbnail: String?,
    val coverLastModified: Long,
    val errorId: Long,
    val messageId: Long,
    val lastUpdate: Long,
    // KMK -->
    /** Source url of the manga, used to find its custom cover in the storage folder. */
    val mangaUrl: String,
    // KMK <--
)
