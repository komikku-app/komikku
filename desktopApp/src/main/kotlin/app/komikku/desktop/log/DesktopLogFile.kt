package app.komikku.desktop.log

import app.komikku.desktop.compat.DesktopLog
import exh.log.EHLogLevel
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * KMK: the desktop's log file (P12; Android's "Dump crash logs" writes logcat to a file to share, the desktop keeps one
 * and Settings → Advanced opens its folder). Every message the desktop log prints ([DesktopLog]) is also appended to
 * [file]; once it is larger than [maxBytes] it becomes [previousFile] (the older one is dropped), so at most two
 * files of about that size are kept. Write failures never reach the caller.
 *
 * From the "Extra" level on ([DesktopLog.DEBUG] or more verbose) the HTTP log writes two entries per request, which
 * would rotate a failure and the start line out of both files within minutes (REVIEW_STEP_TEXT_CLASSES.md finding
 * 3). So the files rotate at [verboseMaxBytes] while that level is on (two files of 8 MiB hold several thousand
 * requests and stay bounded), and every new file starts with [header] again, the start line of this run.
 */
class DesktopLogFile(
    val directory: File,
    private val maxBytes: Long = 2L * 1024 * 1024,
    private val verboseMaxBytes: Long = 8L * 1024 * 1024,
) {

    /** The start line of this run ([start]), written again at the top of each new file after a rotation. */
    @Volatile
    var header: String? = null

    val file: File get() = File(directory, "komikku.log")
    val previousFile: File get() = File(directory, "komikku.1.log")

    private var writer: Writer? = null
    private var size = 0L

    @Synchronized
    fun append(priority: Int, tag: String, message: String) {
        try {
            val line = "${LocalDateTime.now().format(timeFormat)} ${DesktopLog.priorityLetter(priority)}/$tag: $message\n"
            val out = writer ?: open()
            out.write(line)
            out.flush()
            size += line.toByteArray().size
            if (size > if (DesktopLog.isLoggable(DesktopLog.DEBUG)) verboseMaxBytes else maxBytes) rotate()
        } catch (_: Exception) {
            // A log that cannot be written must not break the caller (nor log about itself)
            closeWriter()
        }
    }

    @Synchronized
    fun close() = closeWriter()

    private fun open(): Writer {
        directory.mkdirs()
        size = file.length()
        return FileOutputStream(file, true).bufferedWriter().also { writer = it }
    }

    private fun rotate() {
        closeWriter()
        previousFile.delete()
        file.renameTo(previousFile)
        size = 0
        header?.let { header ->
            val line = "${LocalDateTime.now().format(timeFormat)} ${DesktopLog.priorityLetter(DesktopLog.INFO)}/$START_TAG: " +
                "$header (continued from ${previousFile.name})\n"
            open().apply {
                write(line)
                flush()
            }
            size = line.toByteArray().size.toLong()
        }
    }

    private fun closeWriter() {
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        writer = null
    }

    companion object {
        private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

        /** Where the app keeps its log files: `logs` in its data folder. */
        fun directoryFor(dataDir: File): File = File(dataDir, "logs")

        /** The file sink the app installed ([install]), for "Open the log folder". */
        @Volatile
        var current: DesktopLogFile? = null
            private set

        /**
         * Sends the desktop log to [directory]'s log file as well as where it went so far, and writes uncaught
         * exceptions there too (Android's crash logs) before the previous handler runs.
         */
        fun install(directory: File): DesktopLogFile {
            current?.let { return it }
            val logFile = DesktopLogFile(directory)
            val previous = DesktopLog.sink
            DesktopLog.sink = { priority, tag, message ->
                previous(priority, tag, message)
                logFile.append(priority, tag, message)
            }
            val handler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                DesktopLog.log(DesktopLog.ERROR, "Crash", "Uncaught exception in ${thread.name}", error)
                handler?.uncaughtException(thread, error)
            }
            current = logFile
            return logFile
        }

        /**
         * [install]s the log file of [dataDir] and logs the start line ([startLine]): a normal start logs nothing else
         * at the default level, and the file would not exist (macOS on-device pass, F1).
         */
        fun start(dataDir: File, version: String): DesktopLogFile {
            val logFile = install(directoryFor(dataDir))
            val line = startLine(version, dataDir)
            logFile.header = line
            DesktopLog.log(DesktopLog.INFO, START_TAG, line)
            return logFile
        }

        /** App version, system and architecture, Java and data folder of this start. */
        fun startLine(version: String, dataDir: File): String =
            "Komikku $version on ${System.getProperty("os.name")} ${System.getProperty("os.version")} " +
                "(${System.getProperty("os.arch")}), Java ${System.getProperty("java.runtime.version")} " +
                "(${System.getProperty("java.vendor")}), data folder ${dataDir.absolutePath}"

        const val START_TAG = "Start"

        /**
         * The desktop log priority for SY's "Log level" ([EHLogLevel], Android's verbose logging in Komikku): minimal =
         * info, extra = debug, extreme = verbose.
         */
        fun priorityFor(level: Int): Int = when (level) {
            EHLogLevel.MINIMAL.ordinal -> DesktopLog.INFO
            EHLogLevel.EXTRA.ordinal -> DesktopLog.DEBUG
            else -> DesktopLog.VERBOSE
        }

        /** Applies the "Log level" [level] at once, unless the system property `komikku.log.level` sets the level. */
        fun applyLevel(level: Int, property: String? = System.getProperty("komikku.log.level")) {
            if (DesktopLog.priorityFromName(property) != null) return
            DesktopLog.minPriority = priorityFor(level)
        }
    }
}
