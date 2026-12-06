package tachiyomi.data.libraryUpdateError

import tachiyomi.domain.libraryUpdateError.model.LibraryUpdateErrorWithRelations

val libraryUpdateErrorWithRelationsMapper:
    (Long, String, Long, Boolean, String?, Long, Long, Long, Long, String) -> LibraryUpdateErrorWithRelations =
    { mangaId, mangaTitle, mangaSource, favorite, mangaThumbnail, coverLastModified, errorId, messageId, lastUpdate, mangaUrl ->
        LibraryUpdateErrorWithRelations(
            mangaId = mangaId,
            mangaTitle = mangaTitle,
            mangaSource = mangaSource,
            favorite = favorite,
            mangaThumbnail = mangaThumbnail,
            coverLastModified = coverLastModified,
            errorId = errorId,
            messageId = messageId,
            lastUpdate = lastUpdate,
            mangaUrl = mangaUrl,
        )
    }
