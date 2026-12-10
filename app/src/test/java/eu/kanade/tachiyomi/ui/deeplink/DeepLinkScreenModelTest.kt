package eu.kanade.tachiyomi.ui.deeplink

import android.app.Application
import android.content.Context
import android.util.Log
import cafe.adriel.voyager.core.annotation.InternalVoyagerApi
import cafe.adriel.voyager.core.model.ScreenModelStore
import cafe.adriel.voyager.core.screen.Screen
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.ResolvableSource
import eu.kanade.tachiyomi.source.online.UriType
import eu.kanade.tachiyomi.util.system.toast
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

class DeepLinkScreenModelTest {

    @BeforeEach
    fun setUp() {
        // screenModelScope runs on the main dispatcher
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // XLog isn't set up in unit tests, so logging the failure falls back to android.util.Log
        mockkStatic(Log::class)
        every { Log.getStackTraceString(any()) } returns ""
        every { Log.println(any(), any(), any()) } returns 0
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
        Dispatchers.resetMain()
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a link the extension fails to resolve shows no results instead of crashing`(throwsError: Boolean) =
        runBlocking<Unit> {
            // Offline, or an extension calling TODO()
            val failure = if (throwsError) NotImplementedError("getManga") else IOException("offline")
            val source = mockk<ResolvableSource> {
                every { id } returns 1L
                every { getUriType(any()) } returns UriType.Manga
                coEvery { getManga(any()) } throws failure
            }
            val model = DeepLinkScreenModel(
                query = "https://source.example/manga/1",
                sourceManager = mockk { every { getAll() } returns listOf(source) },
                networkToLocalManga = mockk(),
                getChapterByUrlAndMangaId = mockk(),
                updateMangaFromRemote = mockk(),
            )

            withTimeout(10.seconds) {
                model.state.first { it != DeepLinkScreenModel.State.Loading }
            } shouldBe DeepLinkScreenModel.State.NoResults
        }

    @Test
    fun `a link whose extension cancels its own resolve shows no results instead of loading`() = runBlocking<Unit> {
        val source = mockk<ResolvableSource> {
            every { id } returns 1L
            every { getUriType(any()) } returns UriType.Manga
            // Like an extension timing out on its own with withTimeout
            coEvery { getManga(any()) } throws CancellationException("getManga")
        }
        val model = DeepLinkScreenModel(
            query = "https://source.example/manga/1",
            sourceManager = mockk { every { getAll() } returns listOf(source) },
            networkToLocalManga = mockk(),
            getChapterByUrlAndMangaId = mockk(),
            updateMangaFromRemote = mockk(),
        )

        withTimeout(10.seconds) {
            model.state.first { it != DeepLinkScreenModel.State.Loading }
        } shouldBe DeepLinkScreenModel.State.NoResults
    }

    @OptIn(InternalVoyagerApi::class)
    @Test
    fun `leaving the screen while a link resolves leaves its state alone`() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val source = mockk<ResolvableSource> {
            every { id } returns 1L
            every { getUriType(any()) } returns UriType.Manga
            coEvery { getManga(any()) } coAnswers {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    // Ends the resolve after Voyager has dropped the screen's scope, as a slow network call would
                    Thread.sleep(100)
                    cancelled.complete(Unit)
                }
            }
        }
        // Through the store, as the app creates it, so that closing the screen cancels its scope
        val holder = "DeepLinkScreenModelTest"
        val model = ScreenModelStore.getOrPut(holder, null) {
            DeepLinkScreenModel(
                query = "https://source.example/manga/1",
                sourceManager = mockk { every { getAll() } returns listOf(source) },
                networkToLocalManga = mockk(),
                getChapterByUrlAndMangaId = mockk(),
                updateMangaFromRemote = mockk(),
            )
        }
        withTimeout(10.seconds) { started.await() }

        ScreenModelStore.onDispose(mockk<Screen> { every { key } returns holder })

        withTimeout(10.seconds) { cancelled.await() }
        // Time for the resolve to end and its completion handler to run
        delay(500)
        model.state.value shouldBe DeepLinkScreenModel.State.Loading
    }

    @ParameterizedTest
    @ValueSource(strings = ["getUriType", "getChapter", "timeout", "getMangaUpdate", "noChapters"])
    fun `a chapter link whose chapter the extension fails to resolve opens the title`(failing: String) =
        runBlocking<Unit> {
            // The chapter's error is shown in a toast, from the Application in Injekt
            val previousInjekt = Injekt
            try {
                Injekt = InjektScope(DefaultRegistrar()).apply { addSingleton(mockk<Application>()) }
                mockkStatic("eu.kanade.tachiyomi.util.system.ToastExtensionsKt")
                every { any<Context>().toast(any<String>(), any(), any()) } returns mockk()
                mockkStatic("tachiyomi.core.common.i18n.LocalizeKt")
                every { any<Context>().stringResource(MR.strings.no_chapters_error) } returns "No chapters found"
                val manga = Manga.create().copy(id = 1L, source = 1L, url = "/manga/1")
                // Like an extension calling TODO() when checking the link again for its chapter, getting the chapter or
                // getting the chapter list of a title the library doesn't have the chapter of, timing out on its own
                // with withTimeout, or returning an empty chapter list
                val failure = when (failing) {
                    "timeout" -> CancellationException(failing)
                    "noChapters" -> NoChaptersException()
                    else -> NotImplementedError(failing)
                }
                val source = mockk<ResolvableSource> {
                    every { id } returns 1L
                    if (failing == "getUriType") {
                        every { getUriType(any()) } returns UriType.Chapter andThenThrows failure
                    } else {
                        every { getUriType(any()) } returns UriType.Chapter
                    }
                    coEvery { getManga(any()) } returns SManga.create().apply {
                        url = "/manga/1"
                        title = "Title"
                    }
                    if (failing == "getMangaUpdate" || failing == "noChapters") {
                        coEvery { getChapter(any()) } returns SChapter.create().apply {
                            url = "/chapter/1"
                            name = "Chapter 1"
                        }
                    } else {
                        coEvery { getChapter(any()) } throws failure
                    }
                }
                val model = DeepLinkScreenModel(
                    query = "https://source.example/chapter/1",
                    sourceManager = mockk { every { getAll() } returns listOf(source) },
                    networkToLocalManga = mockk<NetworkToLocalManga> {
                        coEvery { this@mockk(any<Manga>()) } returns manga
                    },
                    getChapterByUrlAndMangaId = mockk {
                        coEvery { await(any(), any()) } returns null
                    },
                    // UpdateMangaFromRemote returns the extension's failure in its Result
                    updateMangaFromRemote = mockk {
                        coEvery { this@mockk(any<Manga>(), any(), any(), any(), any(), any()) } returns
                            Result.failure(failure)
                    },
                )
                withTimeout(10.seconds) {
                    model.state.first { it != DeepLinkScreenModel.State.Loading }
                } shouldBe DeepLinkScreenModel.State.Result(manga)
                val message =
                    if (failing == "noChapters") "No chapters found" else "${failure::class.simpleName}: $failing"
                verify { any<Context>().toast(message, any(), any()) }
            } finally {
                unmockkStatic("tachiyomi.core.common.i18n.LocalizeKt")
                unmockkStatic("eu.kanade.tachiyomi.util.system.ToastExtensionsKt")
                Injekt = previousInjekt
            }
        }
}
