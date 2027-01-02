package tachiyomi.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver

/** A real database with the app's schema and foreign keys on, kept in memory. */
class InMemoryDatabase : AutoCloseable {

    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)

    val database = Database(
        driver = driver,
        historyAdapter = History.Adapter(
            last_readAdapter = DateColumnAdapter,
        ),
        mangasAdapter = Mangas.Adapter(
            genreAdapter = StringListColumnAdapter,
            update_strategyAdapter = UpdateStrategyColumnAdapter,
            memoAdapter = MemoColumnAdapter,
        ),
        chaptersAdapter = Chapters.Adapter(
            memoAdapter = MemoColumnAdapter,
        ),
    )

    init {
        Database.Schema.create(driver)
        execute("PRAGMA foreign_keys = ON")
    }

    fun execute(sql: String) {
        driver.execute(null, sql, 0)
    }

    override fun close() {
        driver.close()
    }
}
