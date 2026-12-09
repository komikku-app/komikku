package exh.md.handlers

import android.app.Application
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.newCachelessCallWithProgress
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import exh.log.xLogD
import exh.md.dto.AtHomeDto
import exh.md.service.MangaDexService
import exh.md.utils.MdApi
import exh.md.utils.MdUtil
import okhttp3.Call
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class PageHandler(
    private val service: MangaDexService,
    private val mangaPlusHandler: MangaPlusHandler,
    private val comikeyHandler: ComikeyHandler,
    private val bilibiliHandler: BilibiliHandler,
    private val azukiHandler: AzukiHandler,
    private val mangaHotHandler: MangaHotHandler,
    private val namicomiHandler: NamicomiHandler,
) {

    suspend fun fetchPageList(chapter: SChapter, usePort443Only: Boolean, dataSaver: Boolean): List<Page> {
        return withIOContext {
            val chapterResponse = service.viewChapter(MdUtil.getChapterId(chapter.url))

            // KMK -->
            if (chapterResponse.data.attributes.isUnavailable) {
                // Listed with the extension's "include unavailable chapters" preference, but it has no pages
                throw Exception(Injekt.get<Application>().stringResource(KMR.strings.mangadex_chapter_unavailable))
            }
            // The source of every language puts the chapter's language in front of the group: "[en] MangaPlus"
            val group = chapter.scanlator?.replace(LANGUAGE_PREFIX_REGEX, "")
            // KMK <--

            if (chapterResponse.data.attributes.externalUrl != null && chapterResponse.data.attributes.pages == 0) {
                when {
                    /* KMK --> */ group /* KMK <-- */.equals("mangaplus", true) -> mangaPlusHandler.fetchPageList(
                        chapterResponse.data.attributes.externalUrl,
                        dataSaver = dataSaver,
                    )
                    /*chapter.scanlator.equals("comikey", true) -> comikeyHandler.fetchPageList(
                        chapterResponse.data.attributes.externalUrl
                    )*/
                    /* KMK --> */ group /* KMK <-- */.equals("bilibili comics", true) -> bilibiliHandler.fetchPageList(
                        chapterResponse.data.attributes.externalUrl,
                        chapterResponse.data.attributes.chapter.toString(),
                    )
                    /* KMK --> */ group /* KMK <-- */.equals("azuki manga", true) -> azukiHandler.fetchPageList(
                        chapterResponse.data.attributes.externalUrl,
                    )
                    /* KMK --> */ group /* KMK <-- */.equals("mangahot", true) -> mangaHotHandler.fetchPageList(
                        chapterResponse.data.attributes.externalUrl,
                    )
                    /* KMK --> */ group /* KMK <-- */.equals("namicomi", true) -> namicomiHandler.fetchPageList(
                        chapterResponse.data.attributes.externalUrl,
                        dataSaver = dataSaver,
                    )
                    else -> throw Exception("${chapter.scanlator} not supported")
                }
            } else {
                val atHomeRequestUrl = if (usePort443Only) {
                    "${MdApi.atHomeServer}/${MdUtil.getChapterId(chapter.url)}?forcePort443=true"
                } else {
                    "${MdApi.atHomeServer}/${MdUtil.getChapterId(chapter.url)}"
                }

                val atHomeResponse = service.getAtHomeServer(atHomeRequestUrl)

                pageListParse(atHomeRequestUrl, atHomeResponse, dataSaver)
            }
        }
    }

    // KMK -->
    /**
     * MD@Home pages are loaded by the extension's image request, which expects [Page.url] as
     * `<MD@Home base url>,<at-home request url>,<time fetched in epoch ms>`: it asks the at-home url for a new base url
     * once that time is older than the token lifespan.
     */
    // KMK <--
    private fun pageListParse(
        atHomeRequestUrl: String,
        atHomeDto: AtHomeDto,
        dataSaver: Boolean,
    ): List<Page> {
        val hash = atHomeDto.chapter.hash
        val pageArray = if (dataSaver) {
            atHomeDto.chapter.dataSaver.map { "/data-saver/$hash/$it" }
        } else {
            atHomeDto.chapter.data.map { "/data/$hash/$it" }
        }
        val now = System.currentTimeMillis()

        return pageArray.mapIndexed { pos, imgUrl ->
            Page(pos, "${atHomeDto.baseUrl},$atHomeRequestUrl,$now", imgUrl)
        }
    }

    fun getImageCall(page: Page): Call? {
        xLogD(page.imageUrl)
        return when {
            page.imageUrl?.contains("mangaplus", true) == true -> {
                mangaPlusHandler.client.newCachelessCallWithProgress(GET(page.imageUrl!!, mangaPlusHandler.headers), page)
            }
            page.imageUrl?.contains("comikey", true) == true -> {
                comikeyHandler.client.newCachelessCallWithProgress(GET(page.imageUrl!!), page)
            }
            page.imageUrl?.contains("/bfs/comic/", true) == true -> {
                bilibiliHandler.client.newCachelessCallWithProgress(GET(page.imageUrl!!, bilibiliHandler.headers), page)
            }
            page.imageUrl?.contains("azuki", true) == true -> {
                azukiHandler.client.newCachelessCallWithProgress(GET(page.imageUrl!!), page)
            }
            page.imageUrl?.contains("mangahot", true) == true -> {
                mangaHotHandler.client.newCachelessCallWithProgress(GET(page.imageUrl!!), page)
            }
            page.imageUrl?.contains("namicomi", true) == true -> {
                namicomiHandler.client.newCachelessCallWithProgress(GET(page.imageUrl!!), page)
            }
            else -> null
        }
    }

    suspend fun getImageUrl(page: Page, superMethod: suspend (Page) -> String): String {
        return when {
            page.url.contains("/bfs/comic/") -> {
                bilibiliHandler.getImageUrl(page)
            }
            else -> superMethod(page)
        }
    }

    // KMK -->
    private companion object {
        val LANGUAGE_PREFIX_REGEX = Regex("""^\[[A-Za-z-]+] """)
    }
    // KMK <--
}
