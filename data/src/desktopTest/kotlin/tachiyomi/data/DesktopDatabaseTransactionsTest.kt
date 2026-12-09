package tachiyomi.data

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * KMK: the desktop's database handler is `master`'s `AndroidDatabaseHandler` (`DesktopDatabase.createHandler` passes
 * only a query dispatcher), so it had the fault `master` fixed in `01ef70abfd`: a transaction blocks a thread of the
 * transaction dispatcher until its caller, resumed on `Dispatchers.IO`, runs it, and with both on `Dispatchers.IO` a
 * burst of 64 or more transactions blocked every IO thread. The handler's default transaction dispatcher now has its
 * own thread budget.
 */
class DesktopDatabaseTransactionsTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `a burst of transactions started from Dispatchers IO finishes`() {
        val driver = DesktopDatabase.createDriver(tempDir.resolve("tachiyomi.db"))
        val handler = DesktopDatabase.createHandler(DesktopDatabase.createDatabase(driver), driver)
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val finished = AtomicInteger()
        try {
            val jobs = (1..TRANSACTIONS).map {
                scope.launch {
                    handler.await(inTransaction = true) { categoriesQueries.getCategories().executeAsList() }
                    finished.incrementAndGet()
                }
            }
            // Before the fix this stopped after a few dozen transactions and never finished
            runBlocking { withTimeoutOrNull(TIMEOUT_MILLIS) { jobs.joinAll() } }
            finished.get() shouldBe TRANSACTIONS
        } finally {
            scope.cancel()
            driver.close()
        }
    }

    private companion object {
        const val TRANSACTIONS = 300
        const val TIMEOUT_MILLIS = 30_000L
    }
}
