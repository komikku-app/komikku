package eu.kanade.tachiyomi.source.online.english

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.MetadataSource
import eu.kanade.tachiyomi.source.online.NamespaceSource
import eu.kanade.tachiyomi.source.online.UrlImportableSource
import eu.kanade.tachiyomi.util.asJsoup
import exh.metadata.metadata.EightMusesSearchMetadata
import exh.metadata.metadata.base.RaisedTag
import exh.source.DelegatedHttpSource
import exh.util.urlImportFetchSearchMangaSuspend
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import rx.Observable
import tachiyomi.core.common.util.lang.runAsObservable

class EightMuses(delegate: HttpSource, val context: Context) :
    DelegatedHttpSource(delegate),
    MetadataSource<EightMusesSearchMetadata, Document>,
    UrlImportableSource,
    NamespaceSource {
    override val metaClass = EightMusesSearchMetadata::class
    override fun newMetaInstance() = EightMusesSearchMetadata()
    override val lang = "en"

    // Support direct URL importing
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        return urlImportFetchSearchMangaSuspend(context, query) {
            super.getSearchManga(page, query, filters)
        }
    }

    override val overridesMangaDetails = true

    @Deprecated("Use the combined suspend API instead", replaceWith = ReplaceWith("getMangaUpdate"))
    override fun fetchMangaDetails(manga: SManga): Observable<SManga> {
        return runAsObservable {
            // KMK -->
            // The album's page. An extension built on extensions-lib 1.6 has no mangaDetailsRequest
            val response = client.newCall(GET(getMangaUrl(manga), headers)).awaitSuccess()
            // KMK <--
            parseToManga(manga, response.asJsoup())
        }
    }

    data class SelfContents(val albums: List<Element>, val images: List<Element>)

    private fun parseSelf(doc: Document): SelfContents {
        // Parse self
        val gc = doc.select(".gallery .c-tile")

        // Check if any in self
        // KMK -->
        // 8muses moved its albums from /comics to /porn
        val selfAlbums = gc.filter { element -> ALBUM_PATH_REGEX.containsMatchIn(element.attr("href")) }
        val selfImages = gc.filter { element -> PICTURE_PATH_REGEX.containsMatchIn(element.attr("href")) }
        // KMK <--

        return SelfContents(selfAlbums, selfImages)
    }

    override suspend fun parseIntoMetadata(metadata: EightMusesSearchMetadata, input: Document) {
        with(metadata) {
            path = input.location().toUri().pathSegments

            val breadcrumbs = input.selectFirst(".top-menu-breadcrumb > ol")

            title = breadcrumbs!!.selectFirst("li:nth-last-child(1) > a")!!.text()

            thumbnailUrl = parseSelf(input).let { it.albums + it.images }.firstOrNull()
                ?.selectFirst(".lazyload")
                ?.attr("data-src")?.let {
                    baseUrl + it
                }

            tags.clear()
            tags += RaisedTag(
                EightMusesSearchMetadata.ARTIST_NAMESPACE,
                breadcrumbs.selectFirst("li:nth-child(2) > a")!!.text(),
                EightMusesSearchMetadata.TAG_TYPE_DEFAULT,
            )
            tags += input.select(".album-tags a").map {
                RaisedTag(
                    EightMusesSearchMetadata.TAGS_NAMESPACE,
                    it.text(),
                    EightMusesSearchMetadata.TAG_TYPE_DEFAULT,
                )
            }
        }
    }

    override val matchingHosts = listOf(
        "www.8muses.com",
        "comics.8muses.com",
        "8muses.com",
    )

    override suspend fun mapUrlToMangaUrl(uri: Uri): String {
        var path = uri.pathSegments.drop(2)
        if (uri.pathSegments[1].lowercase() == "picture") {
            path = path.dropLast(1)
        }
        // KMK -->
        return "/${uri.pathSegments[0]}/album/${path.joinToString("/")}"
        // KMK <--
    }

    // KMK -->
    private companion object {
        val ALBUM_PATH_REGEX = Regex("^/(comics|porn)/album")
        val PICTURE_PATH_REGEX = Regex("^/(comics|porn)/picture")
    }
    // KMK <--
}
