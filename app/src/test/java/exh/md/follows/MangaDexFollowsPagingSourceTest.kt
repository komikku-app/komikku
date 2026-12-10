package exh.md.follows

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.online.all.MangaDex
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.source.model.SourceNotInstalledException
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class MangaDexFollowsPagingSourceTest {

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        // The paging source gets NetworkToLocalManga from Injekt
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply { addSingleton(mockk<NetworkToLocalManga>()) }
    }

    @AfterEach
    fun tearDown() {
        Injekt = previousInjekt
    }

    @Test
    fun `Komikku's MangaDex gives its follows`() = runBlocking {
        val page = MangasPage(emptyList(), hasNextPage = false)
        val mangaDex = mockk<MangaDex> { coEvery { fetchFollows(1) } returns page }

        MangaDexFollowsPagingSource(mangaDex).requestNextPage(1) shouldBeSameInstanceAs page
    }

    @Test
    fun `a source that isn't Komikku's MangaDex fails the page instead of crashing`() {
        // A stub while the sources load, or the extension's own source when building Komikku's MangaDex failed
        val source = mockk<Source>()

        shouldThrow<SourceNotInstalledException> {
            runBlocking { MangaDexFollowsPagingSource(source).requestNextPage(1) }
        }
    }
}
