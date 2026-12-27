package exh.log

import com.elvishew.xlog.internal.DefaultsFactory
import com.elvishew.xlog.printer.Printer
import com.elvishew.xlog.printer.file.backup.BackupStrategy
import com.elvishew.xlog.printer.file.naming.FileNameGenerator
import com.hippo.unifile.UniFile
import java.io.BufferedWriter
import java.io.IOException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.days
import com.elvishew.xlog.flattener.Flattener2 as Flattener

/**
 * Log [Printer] using file system. When print a log, it will print it to the specified file.
 *
 * Use the [Builder] to construct a [EnhancedFilePrinter] object.
 *
 * @param folder The folder path of log file.
 * @param fileNameGenerator the file name generator for log file.
 * @param backupStrategy the backup strategy for log file.
 * @param cleanStrategy The clean strategy for log file.
 * @param flattener The flattener when print a log.
 *
 */
@Suppress("unused")
class EnhancedFilePrinter internal constructor(
    private val folder: UniFile,
    private val fileNameGenerator: FileNameGenerator,
    private val backupStrategy: BackupStrategy,
    private val flattener: Flattener,
) : Printer {
    /**
     * Log writer.
     */
    private val writer: Writer

    @Volatile
    private var worker: Worker? = null

    override fun println(logLevel: Int, tag: String, msg: String) {
        val timeMillis = System.currentTimeMillis()
        if (USE_WORKER) {
            val worker = worker ?: return
            if (!worker.isStarted()) {
                worker.start()
            }
            worker.enqueue(LogItem(timeMillis, logLevel, tag, msg))
        } else {
            // KMK -->
            // Without the worker any thread writes: one at a time, closing the file after each log
            synchronized(writer) {
                doPrintln(timeMillis, logLevel, tag, msg)
                writer.release()
            }
            // KMK <--
        }
    }

    // KMK -->

    /**
     * Wait until the logs printed so far are written to the file, until [deadlineNanos] ([System.nanoTime]) at most.
     */
    private fun flush(deadlineNanos: Long) {
        worker?.awaitWritten(deadlineNanos)
    }
    // KMK <--

    /**
     * Do the real job of writing log to file.
     */
    private fun doPrintln(timeMillis: Long, logLevel: Int, tag: String, msg: String) {
        val lastFileName = writer.lastFileName
        if (fileNameGenerator.isFileNameChangeable) {
            val newFileName = fileNameGenerator.generateFileName(logLevel, System.currentTimeMillis())
            require(
                !(
                    newFileName == null ||
                        newFileName.trim {
                            it <= ' '
                        }.isEmpty()
                    ),
            ) { "File name should not be empty." }
            if (newFileName != lastFileName) {
                if (writer.isOpened) {
                    writer.close()
                }
                cleanLogFilesIfNecessary()
                val file = folder.createFile(newFileName)
                if (file == null || writer.open(file).not()) {
                    return
                }
            }
        }
        // KMK -->
        // The file is closed whenever there is nothing left to write: open it again for this line
        if (!writer.isOpened && !writer.reopen()) {
            return
        }
        // KMK <--
        val flattenedLog = flattener.flatten(timeMillis, logLevel, tag, msg).toString()
        writer.appendLog(flattenedLog)
    }

    private val maxTimeMillis = 7.days.inWholeMilliseconds
    private fun shouldClean(file: UniFile): Boolean {
        val currentTimeMillis = System.currentTimeMillis()
        val lastModified = file.lastModified()
        return currentTimeMillis - lastModified > maxTimeMillis
    }

    /**
     * Clean log files if should clean follow strategy
     */
    private fun cleanLogFilesIfNecessary() {
        folder.listFiles().orEmpty()
            .asSequence()
            .filter { shouldClean(it) }
            .forEach { it.delete() }
    }

    /**
     * Builder for [EnhancedFilePrinter].
     * @param folderPath the folder path of log file
     */
    class Builder(private val folder: UniFile) {
        /**
         * The file name generator for log file.
         */
        var fileNameGenerator: FileNameGenerator? = null

        /**
         * The backup strategy for log file.
         */
        var backupStrategy: BackupStrategy? = null

        /**
         * The flattener when print a log.
         */
        var flattener: Flattener? = null

        /**
         * Set the file name generator for log file.
         *
         * @param fileNameGenerator the file name generator for log file
         * @return the builder
         */
        fun fileNameGenerator(fileNameGenerator: FileNameGenerator): Builder {
            this.fileNameGenerator = fileNameGenerator
            return this
        }

        /**
         * Set the backup strategy for log file.
         *
         * @param backupStrategy the backup strategy for log file
         * @return the builder
         */
        fun backupStrategy(backupStrategy: BackupStrategy): Builder {
            this.backupStrategy = backupStrategy
            return this
        }

        /**
         * Set the flattener when print a log.
         *
         * @param flattener the flattener when print a log
         * @return the builder
         */
        fun flattener(flattener: Flattener): Builder {
            this.flattener = flattener
            return this
        }

        /**
         * Build configured [EnhancedFilePrinter] object.
         *
         * @return the built configured [EnhancedFilePrinter] object
         */
        fun build(): EnhancedFilePrinter {
            return EnhancedFilePrinter(
                folder,
                fileNameGenerator ?: DefaultsFactory.createFileNameGenerator(),
                backupStrategy ?: DefaultsFactory.createBackupStrategy(),
                flattener ?: DefaultsFactory.createFlattener2(),
            )
        }

        companion object {
            operator fun invoke(folder: UniFile, block: Builder.() -> Unit): EnhancedFilePrinter {
                return Builder(folder).apply(block).build()
            }
        }
    }

    private data class LogItem(
        var timeMillis: Long,
        var level: Int,
        var tag: String,
        var msg: String,
    )

    /**
     * Work in background, we can enqueue the logs, and the worker will dispatch them.
     */
    private inner class Worker : Runnable {
        private val logs: BlockingQueue<LogItem> = LinkedBlockingQueue()

        @Volatile
        private var started = false

        // KMK -->

        /**
         * How many logs were enqueued, and how many of them the worker is done with.
         */
        private val enqueued = AtomicLong()
        private val handled = AtomicLong()

        @Volatile
        private var thread: Thread? = null

        /**
         * Wait until the logs enqueued so far are written to the file, until [deadlineNanos] at most.
         */
        fun awaitWritten(deadlineNanos: Long) {
            // Logs enqueued from now on are not waited for, so other threads that keep logging don't hold this up
            val target = enqueued.get()
            // A crash can come from a thread that was interrupted: wait all the same, and leave the thread interrupted
            var interrupted = Thread.interrupted()
            try {
                while (handled.get() < target && System.nanoTime() - deadlineNanos < 0) {
                    val thread = thread
                    // Nothing is written while the worker's own thread waits here, or after it has ended
                    if (thread != null && (thread === Thread.currentThread() || !thread.isAlive)) return
                    try {
                        Thread.sleep(AWAIT_WRITTEN_POLL_MILLIS)
                    } catch (e: InterruptedException) {
                        interrupted = true
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt()
            }
        }
        // KMK <--

        /**
         * Enqueue the log.
         *
         * @param log the log to be written to file
         */
        fun enqueue(log: LogItem) {
            // KMK -->
            // Counted before it is in the queue, so the count is never behind the queue
            enqueued.incrementAndGet()
            // The queue has no limit, so there is never anything to wait for. Not put(): on an interrupted
            // thread it throws, which loses the log (of a crash, for example) and the thread's interrupt
            logs.add(log)
            // KMK <--
        }

        /**
         * Whether the worker is started.
         *
         * @return true if started, false otherwise
         */
        fun isStarted(): Boolean {
            synchronized(this) { return started }
        }

        /**
         * Start the worker.
         */
        fun start() {
            synchronized(this) {
                // KMK -->
                // Two threads printing the first logs both find the worker not started: a second thread
                // would write to the file, and close it, while the first one is using it
                if (started) return
                // KMK <--
                Thread(this).start()
                started = true
            }
        }

        override fun run() {
            // KMK -->
            thread = Thread.currentThread()
            // KMK <--
            try {
                var log: LogItem
                while (logs.take().also { log = it } != null) {
                    // KMK -->
                    try {
                        // KMK <--
                        doPrintln(log.timeMillis, log.level, log.tag, log.msg)
                        // KMK -->
                        // Don't keep the file open while waiting for the next log. The log folder is in the
                        // user's storage folder, and a stream opened there holds a stable connection to the
                        // storage provider's process until it is closed: when Android trims that process
                        // while the app is in the background, it kills the app with it (DEPENDENCY DIED).
                        if (logs.isEmpty()) {
                            writer.release()
                        }
                    } finally {
                        handled.incrementAndGet()
                    }
                    // KMK <--
                }
            } catch (e: InterruptedException) {
                e.printStackTrace()
                synchronized(this) { started = false }
                // KMK -->
            } finally {
                writer.release()
                // KMK <--
            }
        }
    }

    /**
     * Used to write the flattened logs to the log file.
     */
    private inner class Writer {
        /**
         * Get the name of last used log file.
         * @return the name of last used log file, maybe null
         */
        var lastFileName: String? = null
            private set

        /**
         * Get the current log file.
         *
         * @return the current log file, maybe null
         */
        var file: UniFile? = null
            private set

        private var bufferedWriter: BufferedWriter? = null

        /**
         * Whether the log file is opened.
         *
         * @return true if opened, false otherwise
         */
        val isOpened: Boolean
            get() = bufferedWriter != null

        /**
         * Open the file of specific name to be written into.
         *
         * @param newFileName the specific file name
         * @return true if opened successfully, false otherwise
         */
        fun open(file: UniFile): Boolean {
            return try {
                // KMK -->
                // Append: the log of the day is opened again after every idle period, by every start of the app and
                // by its crash screen's process
                bufferedWriter = file.openOutputStream(true).bufferedWriter()
                // KMK <--
                lastFileName = file.name
                this.file = file
                true
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }

        /**
         * Close the current log file if it is opened.
         *
         * @return true if closed successfully, false otherwise
         */
        fun close(): Boolean {
            if (bufferedWriter != null) {
                try {
                    bufferedWriter?.close()
                } catch (e: IOException) {
                    e.printStackTrace()
                    return false
                } finally {
                    bufferedWriter = null
                    lastFileName = null
                    file = null
                }
            }
            return true
        }

        // KMK -->

        /**
         * Open the current log file again after [release], to append to it.
         *
         * @return true if opened successfully, false otherwise
         */
        fun reopen(): Boolean {
            val fileName = lastFileName ?: return false
            val file = file ?: return false
            if (open(file)) return true
            // The file may have been deleted while it was closed: find or create it again
            val newFile = folder.createFile(fileName) ?: return false
            return open(newFile)
        }

        /**
         * Close the current log file if it is opened, but remember it so [reopen] can append to it.
         */
        fun release() {
            val bufferedWriter = bufferedWriter ?: return
            this.bufferedWriter = null
            try {
                bufferedWriter.close()
            } catch (e: IOException) {
                e.printStackTrace()
            }
        }
        // KMK <--

        /**
         * Append the flattened log to the end of current opened log file.
         *
         * @param flattenedLog the flattened log
         */
        fun appendLog(flattenedLog: String) {
            val bufferedWriter = bufferedWriter
            requireNotNull(bufferedWriter)
            try {
                bufferedWriter.write(flattenedLog)
                bufferedWriter.newLine()
                bufferedWriter.flush()
            } catch (e: IOException) {
            }
        }
    }

    companion object {
        /**
         * Use worker, write logs asynchronously.
         */
        private const val USE_WORKER = true

        // KMK -->
        private const val AWAIT_WRITTEN_POLL_MILLIS = 5L

        /**
         * The printers of this process, for [flushAll].
         */
        private val printers = CopyOnWriteArrayList<EnhancedFilePrinter>()

        /**
         * Wait until the logs printed so far are written to their files, for [timeoutMillis] at most.
         *
         * The files are written by other threads and are opened again for every burst of logs, so a log
         * printed just before the process is killed, such as a crash, is lost without this.
         */
        fun flushAll(timeoutMillis: Long) {
            val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            printers.forEach { it.flush(deadlineNanos) }
        }
        // KMK <--
    }

    init {
        writer = Writer()
        if (USE_WORKER) {
            worker = Worker()
        }
        // KMK -->
        printers += this
        // KMK <--
    }
}
