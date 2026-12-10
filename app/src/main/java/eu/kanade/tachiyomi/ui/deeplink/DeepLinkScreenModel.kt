package eu.kanade.tachiyomi.ui.deeplink

import android.app.Application
import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.ResolvableSource
import eu.kanade.tachiyomi.source.online.UriType
import eu.kanade.tachiyomi.util.system.toast
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.plus
import mihon.domain.manga.model.toDomainManga
import mihon.domain.source.interactor.UpdateMangaFromRemote
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.domain.chapter.interactor.GetChapterByUrlAndMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class DeepLinkScreenModel(
    query: String = "",
    private val sourceManager: SourceManager = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val getChapterByUrlAndMangaId: GetChapterByUrlAndMangaId = Injekt.get(),
    private val updateMangaFromRemote: UpdateMangaFromRemote = Injekt.get(),
) : StateScreenModel<DeepLinkScreenModel.State>(State.Loading) {

    // KMK -->
    // The extension resolves the link, usually over the network. A failure there (offline, a page that changed, an
    // Error such as TODO()) would crash the app from this coroutine, so it falls back to a global search for the link,
    // as for a link no source recognizes.
    private val resolveFailed = CoroutineExceptionHandler { _, e ->
        xLogE("Failed to resolve a deep link", e)
        mutableState.update { State.NoResults }
    }
    // KMK <--

    init {
        // KMK -->
        // Kept for the check when the resolve ends: once the screen closes, Voyager drops its scope, and reading
        // screenModelScope again returns another scope, which is active
        val scope = screenModelScope
        val resolve = (scope + resolveFailed).launchIO {
            // KMK <--
            val source = sourceManager.getAll()
                .filterIsInstance<ResolvableSource>()
                .firstOrNull { it.getUriType(query) != UriType.Unknown }

            val manga = source?.getManga(query)?.let {
                networkToLocalManga(it.toDomainManga(source.id))
            }

            // KMK -->
            // The title already resolved and is saved, so a failure finding the chapter opens the title, with the error
            // in a toast, instead of falling back to a global search through resolveFailed
            val chapter = try {
                // KMK <--
                if (source?.getUriType(query) == UriType.Chapter && manga != null) {
                    source.getChapter(query)?.let { getChapterFromSChapter(it, manga, source) }
                } else {
                    null
                }
                // KMK -->
            } catch (e: Throwable) {
                // Rethrows only this coroutine's own cancellation: a CancellationException from the extension (its
                // own timeout) is a failure like any other
                ensureActive()
                this@DeepLinkScreenModel.xLogE("Failed to resolve the chapter of a deep link", e)
                val context = Injekt.get<Application>()
                // NoChaptersException, from an empty chapter list, has no message of its own
                val message = if (e is NoChaptersException) {
                    context.stringResource(MR.strings.no_chapters_error)
                } else {
                    with(context) { e.formattedMessage }
                }
                withUIContext { context.toast(message) }
                null
            }
            // KMK <--

            mutableState.update {
                if (manga == null) {
                    State.NoResults
                } else {
                    if (chapter == null) {
                        State.Result(manga)
                    } else {
                        State.Result(manga, chapter.id)
                    }
                }
            }
        }

        // KMK -->
        // A CancellationException the extension throws itself (its own timeout) ends the resolve as cancelled, which
        // skips resolveFailed and left the screen loading: fall back to the global search for it too
        resolve.invokeOnCompletion { cause ->
            if (cause is CancellationException && scope.isActive) {
                xLogE("Failed to resolve a deep link", cause)
                mutableState.update { if (it == State.Loading) State.NoResults else it }
            }
        }
        // KMK <--
    }

    private suspend fun getChapterFromSChapter(sChapter: SChapter, manga: Manga, source: Source): Chapter? {
        val localChapter = getChapterByUrlAndMangaId.await(sChapter.url, manga.id)

        return localChapter
            ?: updateMangaFromRemote(manga = manga, fetchChapters = true)
                // KMK -->
                // Thrown to the catch in init, which shows the error in a toast and opens the title: the title screen
                // only fetches the chapters again, and shows its own error, when the library has none of them
                .getOrThrow()
                // KMK <--
                .newChapters
                .find { it.url == sChapter.url }
    }

    sealed interface State {
        @Immutable
        data object Loading : State

        @Immutable
        data object NoResults : State

        @Immutable
        data class Result(val manga: Manga, val chapterId: Long? = null) : State
    }
}
