package eu.kanade.tachiyomi.extension.all.mangadex

import eu.kanade.tachiyomi.source.online.HttpSource

/**
 * P4 test double of the MangaDex extension (English): only the source ID the SY delegate is chosen by, the real English
 * source's (one of `MANGADEX_IDS`).
 */
class MangaDex : HttpSource() {
    override val name = "MangaDex"
    override val lang = "en"
    override val id = 2499283573021220255L
    override val baseUrl = "https://mangadex.org"
    override val supportsLatest = true
}
