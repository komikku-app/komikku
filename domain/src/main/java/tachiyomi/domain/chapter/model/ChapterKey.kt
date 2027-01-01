// KMK -->
package tachiyomi.domain.chapter.model

// Key shared by copies of the same chapter: its number when recognized, else its exact name.
fun Chapter.uniqueKey(): String =
    if (isRecognizedNumber) "n$chapterNumber" else "s$name"
// KMK <--
