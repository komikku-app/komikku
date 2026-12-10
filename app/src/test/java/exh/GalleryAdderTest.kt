package exh

import android.content.Context
import android.net.Uri
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.online.UrlImportableSource
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import mihon.domain.source.interactor.UpdateMangaFromRemote
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class GalleryAdderTest {

    private val manga = Manga.create().copy(id = 1L, source = SOURCE_ID, url = "/g/1")

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        // GalleryAdder reads the enabled languages and disabled sources from Injekt
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply {
            addSingleton(
                mockk<SourcePreferences> {
                    every { enabledLanguages } returns InMemoryPreference("languages", null, setOf("en"))
                    every { disabledSources } returns InMemoryPreference("disabled", null, emptySet())
                },
            )
        }
        // android.net.Uri is a stub in unit tests
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Uri::class)
        Injekt = previousInjekt
    }

    @Test
    fun `a gallery whose extension throws an Error fails instead of crashing`() = runBlocking<Unit> {
        // Like an extension calling TODO(). UpdateMangaFromRemote returns it as the failure, and getOrThrow() rethrows it.
        val error = NotImplementedError("manga details")
        val source = mockk<UrlImportableSource> {
            every { id } returns SOURCE_ID
            every { matchesUri(any()) } returns true
            every { mapUrlToChapterUrl(any()) } returns null
            coEvery { mapUrlToMangaUrl(any()) } returns manga.url
            every { cleanMangaUrl(any()) } returns manga.url
        }
        val galleryAdder = GalleryAdder(
            updateManga = mockk(),
            updateMangaFromRemote = mockk<UpdateMangaFromRemote> {
                coEvery { this@mockk(any<Manga>(), any(), any(), any(), any(), any()) } returns Result.failure(error)
            },
            networkToLocalManga = mockk<NetworkToLocalManga> {
                coEvery { this@mockk(any<Manga>(), any()) } returns manga
            },
            getChapter = mockk(),
            sourceManager = mockk(),
        )

        galleryAdder.addGallery(mockk<Context>(relaxed = true), URL, forceSource = source)
            .shouldBeInstanceOf<GalleryAddEvent.Fail.Error>()
            .logMessage shouldBe "${error.message} (Gallery: $URL)"
    }

    private companion object {
        const val SOURCE_ID = 1L
        const val URL = "https://example.org/g/1"
    }
}
