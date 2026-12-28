package eu.kanade.tachiyomi.ui.reader.model

data class ViewerChapters(
    val currChapter: ReaderChapter,
    val prevChapter: ReaderChapter?,
    val nextChapter: ReaderChapter?,
    // KMK -->
    val extraNextChapters: List<ReaderChapter> = emptyList(),
    // KMK <--
) {

    fun ref() {
        currChapter.ref()
        prevChapter?.ref()
        nextChapter?.ref()
        // KMK -->
        extraNextChapters.forEach { it.ref() }
        // KMK <--
    }

    fun unref() {
        currChapter.unref()
        prevChapter?.unref()
        nextChapter?.unref()
        // KMK -->
        extraNextChapters.forEach { it.unref() }
        // KMK <--
    }
}
