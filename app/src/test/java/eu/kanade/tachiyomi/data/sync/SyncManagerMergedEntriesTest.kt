package eu.kanade.tachiyomi.data.sync

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergedMangaReference
import exh.source.MERGED_SOURCE_ID
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.CustomMangaRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory

class SyncManagerMergedEntriesTest {

    companion object {
        @JvmStatic
        @BeforeAll
        fun before() {
            // Manga reads custom info through Injekt
            Injekt.addSingletonFactory {
                GetCustomMangaInfo(
                    object : CustomMangaRepository {
                        override fun get(mangaId: Long) = null
                        override fun set(mangaInfo: CustomMangaInfo) = Unit
                    },
                )
            }
        }

        private const val MERGE_URL = "/merged/1"
    }

    private fun reference(source: Long, url: String) = BackupMergedMangaReference(
        isInfoManga = false,
        getChapterUpdates = true,
        chapterSortMode = 0,
        chapterPriority = 0,
        downloadChapters = true,
        mergeUrl = MERGE_URL,
        mangaUrl = url,
        mangaSourceId = source,
    )

    // The merged entry references itself and its children, as SY creates it
    private fun remoteMergedEntry(favorite: Boolean = true) =
        BackupManga(source = MERGED_SOURCE_ID, url = MERGE_URL, title = "Merged").apply {
            this.favorite = favorite
            favoriteModifiedAt = 100
            mergedMangaReferences = listOf(
                reference(MERGED_SOURCE_ID, MERGE_URL),
                reference(1, "/child/1"),
                reference(2, "/child/2"),
            )
        }

    private fun remoteEntry(
        source: Long,
        url: String,
        favorite: Boolean = false,
        favoriteModifiedAt: Long? = null,
    ) = BackupManga(source = source, url = url, title = url).apply {
        this.favorite = favorite
        this.favoriteModifiedAt = favoriteModifiedAt
    }

    private fun localEntry(id: Long, source: Long, url: String, favorite: Boolean) = Manga.create().copy(
        id = id,
        source = source,
        url = url,
        favorite = favorite,
    )

    private val BackupManga.key get() = Pair(source, url)
    private val Manga.key get() = Pair(source, url)

    /**
     * Partitions [remote] against [local]; [different] holds the keys of the local copies that differ from the
     * remote ones, and [comparedLibraryState] records, for each compared entry, whether its library state counted.
     */
    private fun partition(
        remote: List<BackupManga>,
        local: List<Manga>,
        different: Set<Pair<Long, String>> = emptySet(),
        comparedLibraryState: MutableMap<Pair<Long, String>, Boolean> = mutableMapOf(),
    ) = runBlocking {
        partitionRemoteManga(remote, local.associateBy { it.key }) { _, remoteManga, compareLibraryState ->
            comparedLibraryState[remoteManga.key] = compareLibraryState
            remoteManga.key in different
        }
    }

    @Test
    fun `a merged entry synced to a fresh device brings its children before linking them`() {
        val merged = remoteMergedEntry()
        val child1 = remoteEntry(1, "/child/1")
        val child2 = remoteEntry(2, "/child/2")

        val (toRestore, nonFavorites) = partition(listOf(merged, child1, child2), local = emptyList())

        toRestore shouldContainExactlyInAnyOrder listOf(merged, child1, child2)
        nonFavorites shouldContainExactly listOf(child1, child2)
    }

    @Test
    fun `a merged entry that arrived without its children is restored again once they come`() {
        val merged = remoteMergedEntry()
        val child1 = remoteEntry(1, "/child/1")
        val child2 = remoteEntry(2, "/child/2")
        val local = listOf(
            localEntry(1, MERGED_SOURCE_ID, MERGE_URL, favorite = true),
            localEntry(2, 1, "/child/1", favorite = false),
        )

        val (toRestore, _) = partition(listOf(merged, child1, child2), local)

        toRestore shouldContainExactlyInAnyOrder listOf(child2, merged)
    }

    @Test
    fun `a merged entry is restored again for a missing child that is in the library`() {
        val merged = remoteMergedEntry()
        val child1 = remoteEntry(1, "/child/1", favorite = true, favoriteModifiedAt = 100)
        val child2 = remoteEntry(2, "/child/2")
        val local = listOf(
            localEntry(1, MERGED_SOURCE_ID, MERGE_URL, favorite = true),
            localEntry(3, 2, "/child/2", favorite = false),
        )

        val (toRestore, _) = partition(listOf(merged, child1, child2), local)

        toRestore shouldContainExactlyInAnyOrder listOf(child1, merged)
    }

    @Test
    fun `an up-to-date merged entry and its children are left alone`() {
        val local = listOf(
            localEntry(1, MERGED_SOURCE_ID, MERGE_URL, favorite = true),
            localEntry(2, 1, "/child/1", favorite = false),
            localEntry(3, 2, "/child/2", favorite = false),
        )

        val (toRestore, _) = partition(
            listOf(remoteMergedEntry(), remoteEntry(1, "/child/1"), remoteEntry(2, "/child/2")),
            local,
        )

        toRestore.shouldBeEmpty()
    }

    @Test
    fun `a child that changed on the other device is restored without its library state counting`() {
        val child1 = remoteEntry(1, "/child/1")
        val local = listOf(
            localEntry(1, MERGED_SOURCE_ID, MERGE_URL, favorite = true),
            // The child is also in this device's library, which the remote copy doesn't say anything about
            localEntry(2, 1, "/child/1", favorite = true),
            localEntry(3, 2, "/child/2", favorite = false),
        )
        val comparedLibraryState = mutableMapOf<Pair<Long, String>, Boolean>()

        val (toRestore, _) = partition(
            listOf(remoteMergedEntry(), child1, remoteEntry(2, "/child/2")),
            local,
            different = setOf(child1.key),
            comparedLibraryState = comparedLibraryState,
        )

        toRestore shouldContainExactly listOf(child1)
        comparedLibraryState[child1.key] shouldBe false
        comparedLibraryState[Pair(MERGED_SOURCE_ID, MERGE_URL)] shouldBe true
    }

    @Test
    fun `entries outside the library that no merged library entry uses aren't restored`() {
        val unrelated = remoteEntry(3, "/other", favoriteModifiedAt = 50)
        // Children of a merged entry that left the library
        val (toRestore, nonFavorites) = partition(
            listOf(remoteMergedEntry(favorite = false), remoteEntry(1, "/child/1"), unrelated),
            local = emptyList(),
        )

        toRestore.shouldBeEmpty()
        nonFavorites.map { it.url } shouldContainExactly listOf(MERGE_URL, "/child/1", "/other")
    }

    @Test
    fun `an entry sent without a library time doesn't take an entry out of the library`() {
        val local = localEntry(1, 1, "/child/1", favorite = true)

        takesOutOfLibrary(local, remoteEntry(1, "/child/1", favoriteModifiedAt = null)) shouldBe false
    }

    @Test
    fun `a removal with a library time takes the entry out of the library`() {
        val local = localEntry(1, 1, "/manga/1", favorite = true)

        takesOutOfLibrary(local, remoteEntry(1, "/manga/1", favoriteModifiedAt = 100)) shouldBe true
    }

    @Test
    fun `an entry already outside the library isn't taken out again`() {
        val local = localEntry(1, 1, "/manga/1", favorite = false)

        takesOutOfLibrary(local, remoteEntry(1, "/manga/1", favoriteModifiedAt = 100)) shouldBe false
    }

    @Test
    fun `the children of merged library entries are sent once each`() {
        val merged = localEntry(1, MERGED_SOURCE_ID, MERGE_URL, favorite = true)
        val child1 = localEntry(2, 1, "/child/1", favorite = false)
        // Also in the library, so it's sent already
        val child2 = localEntry(3, 2, "/child/2", favorite = true)
        val removedMerged = localEntry(4, MERGED_SOURCE_ID, "/merged/2", favorite = false)
        val childOfRemoved = localEntry(5, 3, "/child/3", favorite = false)
        val children = mapOf(
            merged.id to listOf(merged, child1, child2),
            removedMerged.id to listOf(removedMerged, childOfRemoved),
        )

        val sent = runBlocking {
            withMergedChildren(listOf(merged, child2, removedMerged)) { children[it].orEmpty() }
        }

        sent.map { it.id } shouldContainExactly listOf(1L, 3L, 4L, 2L)
    }
}
