package exh.log

import com.elvishew.xlog.LogLevel
import com.elvishew.xlog.flattener.Flattener2
import com.elvishew.xlog.printer.file.backup.NeverBackupStrategy
import com.elvishew.xlog.printer.file.naming.FileNameGenerator
import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class EnhancedFilePrinterTest {

    @TempDir
    lateinit var folder: File

    private val logFile get() = File(folder, "today.txt")

    @Test
    fun `reopening the log of the day keeps what is in it`() {
        newPrinter().println(LogLevel.INFO, "tag", "a long line from the first start")
        awaitLog("a long line from the first start\n")

        newPrinter().println(LogLevel.INFO, "tag", "second start")
        awaitLog("a long line from the first start\nsecond start\n")
    }

    /** A printer as each start of the app builds one. */
    private fun newPrinter(): EnhancedFilePrinter {
        val uniFolder = mockk<UniFile> {
            every { listFiles() } returns emptyArray()
            every { createFile("today.txt") } answers {
                logFile.createNewFile()
                UniFile.fromFile(logFile)
            }
        }
        return EnhancedFilePrinter.Builder(uniFolder)
            .fileNameGenerator(
                object : FileNameGenerator {
                    override fun isFileNameChangeable() = true
                    override fun generateFileName(logLevel: Int, timestamp: Long) = "today.txt"
                },
            )
            .backupStrategy(NeverBackupStrategy())
            .flattener(Flattener2 { _, _, _, message -> message })
            .build()
    }

    /** The printer writes on its own thread. */
    private fun awaitLog(expected: String) {
        val start = TimeSource.Monotonic.markNow()
        while ((!logFile.exists() || logFile.readText() != expected) && start.elapsedNow() < 5.seconds) {
            Thread.sleep(10)
        }
        logFile.readText() shouldBe expected
    }
}
