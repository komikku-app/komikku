package exh.log

import com.elvishew.xlog.LogLevel
import com.elvishew.xlog.printer.file.backup.NeverBackupStrategy
import com.elvishew.xlog.printer.file.naming.FileNameGenerator
import com.hippo.unifile.UniFile
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class EnhancedFilePrinterTest {

    @TempDir
    lateinit var dir: File

    /** Streams that were opened on a log file and not closed yet. */
    private val openStreams = AtomicInteger()

    /** How many times a log file was opened. */
    private val opens = AtomicInteger()

    @Volatile
    private var fileName = "day-1.txt"

    private val folder: UniFile = mockk {
        every { listFiles() } returns emptyArray()
        every { createFile(any()) } answers { logFile(firstArg()) }
    }

    @Test
    fun `closes the file when there is nothing left to write`() {
        newPrinter().log("a")

        awaitLines(fileName, 1) shouldBe listOf("a")
        openStreams.get() shouldBe 0
    }

    @Test
    fun `opens the same file again after an idle period without looking it up`() {
        val printer = newPrinter()

        printer.log("a")
        awaitLines(fileName, 1)
        printer.log("b")

        awaitLines(fileName, 2) shouldBe listOf("a", "b")
        opens.get() shouldBe 2
        verify(exactly = 1) { folder.createFile(any()) }
    }

    @Test
    fun `reopening the log of the day keeps what is in it`() {
        // A real UniFile, so that it is the file that has to be appended to
        every { folder.createFile(any()) } answers {
            UniFile.fromFile(File(dir, firstArg<String>()).apply { createNewFile() })
        }

        newPrinter().log("a long line from the first start")
        awaitLines(fileName, 1)
        newPrinter().log("second start")

        awaitLines(fileName, 2) shouldBe listOf("a long line from the first start", "second start")
    }

    @Test
    fun `keeps a burst of logs in order`() {
        val printer = newPrinter()
        val messages = List(500) { "line $it" }

        messages.forEach { printer.log(it) }

        awaitLines(fileName, messages.size) shouldBe messages
        openStreams.get() shouldBe 0
    }

    @Test
    fun `keeps the logs of threads that print at the same time`() {
        val printer = newPrinter()
        val start = CountDownLatch(1)

        val threads = List(8) { index ->
            thread {
                start.await()
                repeat(200) { printer.log("thread $index line $it") }
            }
        }
        start.countDown()
        threads.forEach { it.join() }

        val lines = awaitLines(fileName, 8 * 200)
        lines.size shouldBe 8 * 200
        repeat(8) { index ->
            lines.filter { it.startsWith("thread $index ") } shouldBe List(200) { "thread $index line $it" }
        }
        openStreams.get() shouldBe 0
    }

    @Test
    fun `finds the file again when it cannot be opened after an idle period`() {
        every { folder.createFile(any()) } answers {
            // Opens once, then fails as a deleted document does
            val name = firstArg<String>()
            mockk {
                every { this@mockk.name } returns name
                every { openOutputStream(true) } answers { trackedStream(name) } andThenThrows IOException("deleted")
            }
        } andThenAnswer { logFile(firstArg()) }
        val printer = newPrinter()

        printer.log("a")
        awaitLines(fileName, 1)
        printer.log("b")

        awaitLines(fileName, 2) shouldBe listOf("a", "b")
        verify(exactly = 2) { folder.createFile(fileName) }
    }

    @Test
    fun `starts a new file when the file name changes`() {
        val printer = newPrinter()

        printer.log("a")
        awaitLines("day-1.txt", 1)
        fileName = "day-2.txt"
        printer.log("b")
        awaitLines("day-2.txt", 1)
        printer.log("c")

        awaitLines("day-2.txt", 2) shouldBe listOf("b", "c")
        awaitLines("day-1.txt", 1) shouldBe listOf("a")
        openStreams.get() shouldBe 0
    }

    @Test
    fun `flushAll waits until the printed logs are in the file`() {
        every { folder.createFile(any()) } answers {
            slowLogFile(firstArg()) { Thread.sleep(200) }
        }

        newPrinter().log("crash")
        EnhancedFilePrinter.flushAll(timeoutMillis = 10_000)

        File(dir, fileName).readLines() shouldBe listOf("crash")
    }

    @Test
    fun `a crash on an interrupted thread is written and leaves the thread interrupted`() {
        every { folder.createFile(any()) } answers {
            slowLogFile(firstArg()) { Thread.sleep(200) }
        }
        val printer = newPrinter()

        Thread.currentThread().interrupt()
        printer.log("crash")
        EnhancedFilePrinter.flushAll(timeoutMillis = 10_000)
        // Also clears the flag for the rest of the test
        val interrupted = Thread.interrupted()

        interrupted shouldBe true
        File(dir, fileName).readLines() shouldBe listOf("crash")
    }

    @Test
    fun `flushAll gives up at its timeout`() {
        val opening = CountDownLatch(1)
        every { folder.createFile(any()) } answers {
            slowLogFile(firstArg()) { opening.await() }
        }

        try {
            newPrinter().log("a")
            val start = System.nanoTime()
            EnhancedFilePrinter.flushAll(timeoutMillis = 100)

            val waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            (waitedMillis in 100..5_000) shouldBe true
            File(dir, fileName).exists() shouldBe false
        } finally {
            opening.countDown()
        }
        awaitLines(fileName, 1) shouldBe listOf("a")
    }

    private fun newPrinter() = EnhancedFilePrinter(
        folder = folder,
        fileNameGenerator = object : FileNameGenerator {
            override fun isFileNameChangeable() = true
            override fun generateFileName(logLevel: Int, timestamp: Long) = fileName
        },
        backupStrategy = NeverBackupStrategy(),
        flattener = { _, _, _, message -> message },
    )

    private fun EnhancedFilePrinter.log(message: String) = println(LogLevel.WARN, "tag", message)

    private fun logFile(name: String): UniFile = mockk {
        every { this@mockk.name } returns name
        every { openOutputStream(true) } answers { trackedStream(name) }
    }

    /** A log file that runs [beforeOpen] on the worker thread every time it is opened. */
    private fun slowLogFile(name: String, beforeOpen: () -> Unit): UniFile = mockk {
        every { this@mockk.name } returns name
        every { openOutputStream(true) } answers {
            beforeOpen()
            trackedStream(name)
        }
    }

    private fun trackedStream(name: String): OutputStream {
        opens.incrementAndGet()
        openStreams.incrementAndGet()
        return object : FileOutputStream(File(dir, name), true) {
            private val closed = AtomicBoolean()

            override fun close() {
                super.close()
                if (closed.compareAndSet(false, true)) openStreams.decrementAndGet()
            }
        }
    }

    /**
     * Waits until the worker thread has written [count] lines to the file and closed it, then returns the lines.
     */
    private fun awaitLines(name: String, count: Int): List<String> {
        val file = File(dir, name)
        val deadline = System.nanoTime() + 10_000_000_000
        while (true) {
            val lines = if (file.exists()) file.readLines() else emptyList()
            if (lines.size >= count && openStreams.get() == 0) return lines
            check(System.nanoTime() < deadline) { "Timed out with $lines and ${openStreams.get()} open streams" }
            Thread.sleep(5)
        }
    }
}
