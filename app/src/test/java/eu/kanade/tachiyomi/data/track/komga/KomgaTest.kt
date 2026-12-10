package eu.kanade.tachiyomi.data.track.komga

import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.nulls.shouldBeNull
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class KomgaTest {

    private val sourceManager = mockk<SourceManager>()

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        // Komga finds the title's source through Injekt's SourceManager
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply { addSingleton(sourceManager) }
    }

    @AfterEach
    fun tearDown() {
        Injekt = previousInjekt
    }

    @Test
    fun `a title whose extension throws an Error building its client gets no match`() = runBlocking {
        // Like an extension calling TODO()
        val source = mockk<HttpSource> { every { client } throws NotImplementedError("client") }
        every { sourceManager.get(SOURCE_ID) } returns source
        val manga = Manga.create().copy(id = 1L, source = SOURCE_ID, url = "/api/v1/series/1")

        Komga(TRACKER_ID).match(manga).shouldBeNull()
    }

    private companion object {
        const val SOURCE_ID = 1L
        const val TRACKER_ID = 6L
    }
}
