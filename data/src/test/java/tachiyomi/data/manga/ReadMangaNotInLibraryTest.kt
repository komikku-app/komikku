package tachiyomi.data.manga

import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.data.InMemoryDatabase

/**
 * Which entries outside the library count as read: a backup saves them, and clearing the database keeps them.
 */
class ReadMangaNotInLibraryTest {

    private val db = InMemoryDatabase()

    @BeforeEach
    fun setUp() {
        insertManga(NEVER_OPENED)
        insertManga(READ, read = 1, lastRead = 1_000)
        insertManga(IN_PROGRESS, lastPageRead = 3, lastRead = 1_000)
        insertManga(LEFT_ON_FIRST_PAGE, lastRead = 1_000)
        insertManga(REMOVED_FROM_HISTORY, lastRead = 0)
        insertManga(IN_LIBRARY, favorite = 1, lastRead = 1_000)
    }

    @AfterEach
    fun tearDown() = db.close()

    @Test
    fun `a backup includes entries that are only in the history`() {
        val urls = db.database.mangasQueries.getReadMangaNotInLibrary().executeAsList().map { it.url }

        urls shouldContainExactlyInAnyOrder listOf(READ, IN_PROGRESS, LEFT_ON_FIRST_PAGE)
    }

    @Test
    fun `clearing the database keeps entries that are only in the history when read entries are kept`() {
        db.database.mangasQueries.deleteNonLibraryManga(listOf(SOURCE), keepReadManga = 1)

        remainingUrls() shouldContainExactlyInAnyOrder listOf(READ, IN_PROGRESS, LEFT_ON_FIRST_PAGE, IN_LIBRARY)
        historyOf(LEFT_ON_FIRST_PAGE) shouldBe 1
    }

    @Test
    fun `clearing the database removes every entry outside the library when read entries aren't kept`() {
        db.database.mangasQueries.deleteNonLibraryManga(listOf(SOURCE), keepReadManga = 0)

        remainingUrls() shouldContainExactlyInAnyOrder listOf(IN_LIBRARY)
        historyOf(LEFT_ON_FIRST_PAGE) shouldBe 0
    }

    private fun remainingUrls() = db.database.mangasQueries.getAllManga().executeAsList().map { it.url }

    private fun historyOf(url: String) = db.database.historyQueries.getHistoryByMangaId(ids.getValue(url))
        .executeAsList()
        .size

    private val ids = mutableMapOf<String, Long>()

    /** Adds an entry with one chapter, and a history row for it when [lastRead] is set. */
    private fun insertManga(
        url: String,
        favorite: Int = 0,
        read: Int = 0,
        lastPageRead: Int = 0,
        lastRead: Long? = null,
    ) {
        val id = ids.size + 1L
        ids[url] = id
        db.execute(
            """
            INSERT INTO mangas(
                _id, source, url, title, status, favorite, initialized, viewer, chapter_flags, cover_last_modified,
                date_added
            )
            VALUES ($id, $SOURCE, '$url', '$url', 0, $favorite, 1, 0, 0, 0, 0)
            """.trimIndent(),
        )
        db.execute(
            """
            INSERT INTO chapters(
                _id, manga_id, url, name, read, bookmark, last_page_read, chapter_number, source_order, date_fetch,
                date_upload
            )
            VALUES ($id, $id, '$url/1', 'Chapter 1', $read, 0, $lastPageRead, 1, 0, 0, 0)
            """.trimIndent(),
        )
        if (lastRead != null) {
            db.execute("INSERT INTO history(chapter_id, last_read, time_read) VALUES ($id, $lastRead, 0)")
        }
    }

    private companion object {
        const val SOURCE = 1L

        const val NEVER_OPENED = "never-opened"
        const val READ = "read"
        const val IN_PROGRESS = "in-progress"
        const val LEFT_ON_FIRST_PAGE = "left-on-first-page"
        const val REMOVED_FROM_HISTORY = "removed-from-history"
        const val IN_LIBRARY = "in-library"
    }
}
