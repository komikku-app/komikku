package eu.kanade.domain.manga.interactor

import android.app.Application
import androidx.paging.PagingSource
import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.Query
import exh.source.MERGED_SOURCE_ID
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.data.Database
import tachiyomi.data.DatabaseHandler
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MergedMangaReference
import tachiyomi.domain.manga.repository.MangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class SmartSearchMergeTest {

    private val originalManga = Manga.create().copy(
        id = 10L,
        source = 1L,
        url = "/manga/10",
        ogTitle = "Original",
        favorite = true,
    )
    private val foundManga = Manga.create().copy(
        id = 20L,
        source = 2L,
        url = "/manga/20",
        ogTitle = "Found",
    )
    private val mergedManga = originalManga.copy(
        id = 30L,
        source = MERGED_SOURCE_ID,
    )

    private val handler = RecordingDatabaseHandler()
    private val getManga = mockk<GetManga> {
        coEvery { await(originalManga.id) } returns originalManga
        coEvery { await(originalManga.url, MERGED_SOURCE_ID) } returns null
    }
    private val getMergedReferencesById = mockk<GetMergedReferencesById>()
    private val insertMergedReference = mockk<InsertMergedReference>()
    private val networkToLocalManga = mockk<NetworkToLocalManga> {
        coEvery { invoke(any()) } returns mergedManga
    }
    private val deleteMangaById = mockk<DeleteMangaById>()
    private val deleteByMergeId = mockk<DeleteByMergeId>()
    private val getCategories = mockk<GetCategories> {
        coEvery { await(originalManga.id) } returns emptyList<Category>()
    }
    private val mangaRepository = mockk<MangaRepository> {
        coEvery { setMangaCategories(mergedManga.id, emptyList()) } returns Unit
    }

    private val merge = SmartSearchMerge(
        getManga = getManga,
        getMergedReferencesById = getMergedReferencesById,
        insertMergedReference = insertMergedReference,
        networkToLocalManga = networkToLocalManga,
        deleteMangaById = deleteMangaById,
        deleteByMergeId = deleteByMergeId,
        getCategories = getCategories,
        mangaRepository = mangaRepository,
        databaseHandler = handler,
    )

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply {
            addSingleton(mockk<Application>(relaxed = true))
        }
    }

    @AfterEach
    fun tearDown() {
        Injekt = previousInjekt
    }

    @Test
    fun `merge writes the entry, its categories and its references in one transaction`() = runBlocking {
        val references = slot<List<MergedMangaReference>>()
        coEvery { insertMergedReference.awaitAll(capture(references)) } returns Unit
        coEvery { mangaRepository.setMangaCategories(mergedManga.id, emptyList()) } returns Unit

        val result = merge.smartSearchMerge(foundManga, originalManga.id)

        result.id shouldBe mergedManga.id
        handler.inTransaction shouldBe true
        references.captured.map { it.mangaId } shouldContainExactly listOf(10L, 20L, 30L)
    }

    @Test
    fun `failed reference insert propagates out of the transaction so it rolls back`() = runBlocking {
        coEvery { mangaRepository.setMangaCategories(mergedManga.id, emptyList()) } returns Unit
        coEvery { insertMergedReference.awaitAll(any()) } throws IllegalStateException("insert failed")

        shouldThrow<IllegalStateException> {
            merge.smartSearchMerge(foundManga, originalManga.id)
        }
        handler.inTransaction shouldBe true
        coVerify { networkToLocalManga(any()) }
        coVerify { mangaRepository.setMangaCategories(mergedManga.id, emptyList()) }
    }

    @Test
    fun `failed category write aborts before inserting references`() = runBlocking {
        coEvery { mangaRepository.setMangaCategories(mergedManga.id, emptyList()) } throws IllegalStateException("category failed")

        shouldThrow<IllegalStateException> {
            merge.smartSearchMerge(foundManga, originalManga.id)
        }
        handler.inTransaction shouldBe true
        coVerify(exactly = 0) { insertMergedReference.awaitAll(any()) }
    }

    private class RecordingDatabaseHandler : DatabaseHandler {
        var inTransaction: Boolean? = null

        override suspend fun <T> await(inTransaction: Boolean, block: suspend Database.() -> T): T {
            this.inTransaction = inTransaction
            return block(mockk(relaxed = true))
        }

        override suspend fun <T : Any> awaitList(inTransaction: Boolean, block: suspend Database.() -> Query<T>): List<T> =
            error("unused")

        override suspend fun <T : Any> awaitListExecutable(
            inTransaction: Boolean,
            block: suspend Database.() -> ExecutableQuery<T>,
        ): List<T> = error("unused")

        override suspend fun <T : Any> awaitOne(inTransaction: Boolean, block: suspend Database.() -> Query<T>): T =
            error("unused")

        override suspend fun <T : Any> awaitOneExecutable(
            inTransaction: Boolean,
            block: suspend Database.() -> ExecutableQuery<T>,
        ): T = error("unused")

        override suspend fun <T : Any> awaitOneOrNull(inTransaction: Boolean, block: suspend Database.() -> Query<T>): T? =
            error("unused")

        override suspend fun <T : Any> awaitOneOrNullExecutable(
            inTransaction: Boolean,
            block: suspend Database.() -> ExecutableQuery<T>,
        ): T? = error("unused")

        override fun <T : Any> subscribeToList(block: Database.() -> Query<T>): Flow<List<T>> = error("unused")

        override fun <T : Any> subscribeToOne(block: Database.() -> Query<T>): Flow<T> = error("unused")

        override fun <T : Any> subscribeToOneOrNull(block: Database.() -> Query<T>): Flow<T?> = error("unused")

        override fun <T : Any> subscribeToPagingSource(
            countQuery: Database.() -> Query<Long>,
            queryProvider: Database.(Long, Long) -> Query<T>,
        ): PagingSource<Long, T> = error("unused")
    }
}
