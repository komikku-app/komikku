package app.komikku.desktop.instance

import app.komikku.desktop.compat.DesktopLog
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.kmk.KMR
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds

/**
 * [DesktopSingleInstance]: one running instance per data folder. Second starts run in a child JVM where it matters (the
 * lock is per process): they exit with 0 and the running instance's "show window" callback runs; a killed holder's lock
 * is released by the system and its port file ignored; two data folders do not affect each other; a wrong token or
 * garbage is dropped without an answer; no answer within the timeout means "busy" (exit 1). An instance that is shutting
 * down no longer answers, and a slow client holds the listener for one read timeout at most. A start with an address
 * (an OAuth redirect on Windows / Linux) hands it to the running instance instead of asking for the window.
 */
class DesktopSingleInstanceTest {

    @TempDir
    lateinit var tempDir: File

    private val instances = mutableListOf<DesktopSingleInstance>()
    private val children = mutableListOf<Child>()

    @AfterEach
    fun tearDown() {
        children.forEach { it.kill() }
        instances.forEach { it.close() }
    }

    @Test
    fun `a second start exits with code 0 and the running instance shows its window`() {
        val dataDir = folder("data")
        val shown = Semaphore(0)
        primary(dataDir).onShowRequest = { shown.release() }

        val second = startChild(dataDir)

        second.process.waitFor(CHILD_TIMEOUT_S, TimeUnit.SECONDS) shouldBe true
        second.process.exitValue() shouldBe 0
        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
        second.remainingOutput() shouldBe emptyList()
    }

    @Test
    fun `a second start with an address hands it to the running instance and exits with code 0`() {
        val dataDir = folder("data")
        val opened = LinkedBlockingQueue<String>()
        val shown = Semaphore(0)
        primary(dataDir).apply {
            onOpenRequest = { opened.put(it) }
            onShowRequest = { shown.release() }
        }

        val second = startChild(dataDir, open = REDIRECT)

        second.process.waitFor(CHILD_TIMEOUT_S, TimeUnit.SECONDS) shouldBe true
        second.process.exitValue() shouldBe 0
        opened.poll(5, TimeUnit.SECONDS) shouldBe REDIRECT
        shown.availablePermits() shouldBe 0
    }

    @Test
    fun `an address that comes before the window is there is delivered when it is`() {
        val dataDir = folder("data")
        val instance = primary(dataDir)

        DesktopSingleInstance.acquire(dataDir, openAddress = REDIRECT) shouldBe DesktopSingleInstance.Outcome.ShownOther
        val opened = LinkedBlockingQueue<String>()
        instance.onOpenRequest = { opened.put(it) }

        opened.poll(5, TimeUnit.SECONDS) shouldBe REDIRECT
    }

    @Test
    fun `of the addresses that come before the window is there, only the last four are kept`() {
        val dataDir = folder("data")
        val instance = primary(dataDir)
        val addresses = (1..6).map { "komikku://myanimelist-auth?code=$it" }

        addresses.forEach {
            DesktopSingleInstance.acquire(dataDir, openAddress = it) shouldBe DesktopSingleInstance.Outcome.ShownOther
        }
        // Requests are handled one at a time: once this one is answered, the last address is in the buffer
        DesktopSingleInstance.acquire(dataDir) shouldBe DesktopSingleInstance.Outcome.ShownOther
        val opened = LinkedBlockingQueue<String>()
        instance.onOpenRequest = { opened.put(it) }

        List(4) { opened.poll(5, TimeUnit.SECONDS) } shouldBe addresses.takeLast(4)
        opened.poll(300, TimeUnit.MILLISECONDS) shouldBe null
    }

    @Test
    fun `an address with surrounding white space is handed on trimmed, not reported as busy`() {
        val dataDir = folder("data")
        val opened = LinkedBlockingQueue<String>()
        primary(dataDir).onOpenRequest = { opened.put(it) }

        DesktopSingleInstance.acquire(dataDir, openAddress = " \t$REDIRECT \n") shouldBe DesktopSingleInstance.Outcome.ShownOther
        opened.poll(5, TimeUnit.SECONDS) shouldBe REDIRECT
    }

    @Test
    fun `an open request with a wrong token or an address that is empty, too long or not printable ASCII is ignored`() {
        val dataDir = folder("data")
        val opened = LinkedBlockingQueue<String>()
        primary(dataDir, readTimeoutMs = 300).onOpenRequest = { opened.put(it) }
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)
        val endpoint = InstancePortFile.read(portFile).shouldNotBeNull()

        send(endpoint.port, InstanceSignal.openRequest(InstanceSignal.newToken(), REDIRECT)) shouldBe null
        send(endpoint.port, "OPEN ${endpoint.token} \n".toByteArray()) shouldBe null
        send(endpoint.port, "OPEN ${endpoint.token}\n".toByteArray()) shouldBe null
        send(endpoint.port, "OPEN ${endpoint.token} komikku://a?code=a b\n".toByteArray()) shouldBe null
        send(endpoint.port, "OPEN ${endpoint.token} komikku://a?code=\u00e9\n".toByteArray()) shouldBe null
        val tooLong = "komikku://a?code=" + "x".repeat(InstanceSignal.MAX_ADDRESS_BYTES)
        send(endpoint.port, "OPEN ${endpoint.token} $tooLong\n".toByteArray()) shouldBe null
        InstanceSignal.requestOpen(portFile, tooLong, DesktopSingleInstance.ANSWER_TIMEOUT) shouldBe false
        opened.isEmpty() shouldBe true

        val longest = "komikku://a?code=" + "x".repeat(InstanceSignal.MAX_ADDRESS_BYTES - 17)
        InstanceSignal.requestOpen(portFile, longest, DesktopSingleInstance.ANSWER_TIMEOUT) shouldBe true
        opened.poll(5, TimeUnit.SECONDS) shouldBe longest
    }

    @Test
    fun `a second start in the same process is told the folder is taken and signals the first`() {
        val dataDir = folder("data")
        val shown = Semaphore(0)
        primary(dataDir).onShowRequest = { shown.release() }

        DesktopSingleInstance.acquire(dataDir) shouldBe DesktopSingleInstance.Outcome.ShownOther

        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `a show request that comes before the window is there is delivered when it is`() {
        val dataDir = folder("data")
        val instance = primary(dataDir)

        DesktopSingleInstance.acquire(dataDir) shouldBe DesktopSingleInstance.Outcome.ShownOther
        val shown = Semaphore(0)
        instance.onShowRequest = { shown.release() }

        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `the lock of a killed process is released and its stale port file is ignored`() {
        val dataDir = folder("data")
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)
        val holder = startChild(dataDir)
        holder.awaitLine("LOCKED")

        DesktopSingleInstance.acquire(dataDir) shouldBe DesktopSingleInstance.Outcome.ShownOther
        holder.awaitLine("SHOW")
        val stale = InstancePortFile.read(portFile).shouldNotBeNull()

        holder.kill()
        InstancePortFile.read(portFile) shouldBe stale

        val shown = Semaphore(0)
        primary(dataDir).onShowRequest = { shown.release() }
        val current = InstancePortFile.read(portFile).shouldNotBeNull()
        current shouldNotBe stale
        current.token shouldNotBe stale.token
        DesktopSingleInstance.acquire(dataDir) shouldBe DesktopSingleInstance.Outcome.ShownOther
        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `two data folders run side by side`() {
        val first = folder("first")
        val second = folder("second")
        val other = startChild(second)
        other.awaitLine("LOCKED")

        val shown = Semaphore(0)
        primary(first).onShowRequest = { shown.release() }

        other.process.isAlive shouldBe true
        DesktopSingleInstance.acquire(second) shouldBe DesktopSingleInstance.Outcome.ShownOther
        other.awaitLine("SHOW")
        shown.availablePermits() shouldBe 0
        DesktopSingleInstance.acquire(first) shouldBe DesktopSingleInstance.Outcome.ShownOther
        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `a wrong token or a garbage request is ignored and the connection closed`() {
        val dataDir = folder("data")
        val shown = Semaphore(0)
        primary(dataDir, readTimeoutMs = 300).onShowRequest = { shown.release() }
        val endpoint = InstancePortFile.read(dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)).shouldNotBeNull()
        val wrongToken = InstanceSignal.newToken()

        send(endpoint.port, InstanceSignal.request(wrongToken)) shouldBe null
        send(endpoint.port, "SHOW ${endpoint.token} now\n".toByteArray()) shouldBe null
        send(endpoint.port, "QUIT ${endpoint.token}\n".toByteArray()) shouldBe null
        send(endpoint.port, "SHOW ${endpoint.token}".toByteArray()) shouldBe null
        send(endpoint.port, ByteArray(64 * 1024) { 'A'.code.toByte() }) shouldBe null
        val start = System.nanoTime()
        send(endpoint.port, ByteArray(0), endRequest = false) shouldBe null
        (System.nanoTime() - start) / 1_000_000 shouldBeLessThan 3_000L
        shown.availablePermits() shouldBe 0

        send(endpoint.port, InstanceSignal.request(endpoint.token)) shouldBe "OK\n"
        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
        shown.availablePermits() shouldBe 0
    }

    @Test
    fun `a running instance that does not answer within two seconds makes the start report the folder as busy`() {
        val dataDir = folder("data")
        primary(dataDir)
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)
        ServerSocket(0, 1, InstanceSignal.loopback).use { silent ->
            InstancePortFile.write(portFile, InstancePortFile.Endpoint(silent.localPort, InstanceSignal.newToken()))
            var busy: File? = null

            val start = System.nanoTime()
            val exit = shouldThrow<Exit> {
                DesktopSingleInstance.ensure(dataDir, exit = { throw Exit(it) }, showBusy = { busy = it })
            }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000

            exit.code shouldBe 1
            busy shouldBe dataDir
            elapsedMs shouldBeGreaterThanOrEqual DesktopSingleInstance.ANSWER_TIMEOUT.inWholeMilliseconds
            elapsedMs shouldBeLessThan DesktopSingleInstance.ANSWER_TIMEOUT.inWholeMilliseconds + 2_000
        }

        Files.write(portFile, "garbage\n".toByteArray())
        DesktopSingleInstance.acquire(dataDir, answerTimeout = 300.milliseconds) shouldBe
            DesktopSingleInstance.Outcome.OtherNotAnswering
        stringResource(KMR.strings.desktop_single_instance_busy, dataDir.path) shouldContain "\n${dataDir.path}\n"
    }

    @Test
    fun `the port file is readable by its owner only`() {
        val dataDir = folder("data")
        primary(dataDir)
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)
        assumeTrue("posix" in portFile.fileSystem.supportedFileAttributeViews())

        PosixFilePermissions.toString(Files.getPosixFilePermissions(portFile)) shouldBe "rw-------"
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `on Windows the port file's access list allows only the current user`() {
        val dataDir = folder("data")
        primary(dataDir)
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)

        val entry = Files.getFileAttributeView(portFile, AclFileAttributeView::class.java).acl.single()

        entry.type() shouldBe AclEntryType.ALLOW
        val user = System.getProperty("user.name")
        val domain = System.getenv("USERDOMAIN")
        entry.principal().name.lowercase() shouldBe (if (domain.isNullOrBlank()) user else "$domain\\$user").lowercase()
        InstancePortFile.read(portFile).shouldNotBeNull()
    }

    @Test
    fun `a start while the running instance shuts down is not told shown and takes the folder once it is free`() {
        val dataDir = folder("data")
        val quitting = primary(dataDir)
        quitting.onShowRequest = { error("a quitting instance must not be asked to show its window") }

        quitting.stopListening()
        Files.exists(dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)) shouldBe false
        DesktopSingleInstance.acquire(dataDir, answerTimeout = 300.milliseconds) shouldBe
            DesktopSingleInstance.Outcome.OtherNotAnswering
        val exited = thread {
            Thread.sleep(500)
            quitting.close()
        }

        val outcome = DesktopSingleInstance.acquire(dataDir)

        exited.join()
        instances -= quitting
        instances += outcome.shouldBeInstanceOf<DesktopSingleInstance.Outcome.Primary>().instance
    }

    @Test
    fun `a client that sends its request slowly does not keep a real start from being answered`() {
        val dataDir = folder("data")
        val shown = Semaphore(0)
        primary(dataDir).onShowRequest = { shown.release() }
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)
        val endpoint = InstancePortFile.read(portFile).shouldNotBeNull()
        val dripping = Socket(InstanceSignal.loopback, endpoint.port)
        val dripper = thread(isDaemon = true) {
            try {
                repeat(InstanceSignal.MAX_REQUEST_BYTES) {
                    dripping.getOutputStream().apply {
                        write('S'.code)
                        flush()
                    }
                    Thread.sleep(300)
                }
            } catch (_: Exception) {
                // Closed by the server, as it should be
            }
        }
        Thread.sleep(200)

        dripping.use {
            val start = System.nanoTime()
            InstanceSignal.requestShow(portFile, DesktopSingleInstance.ANSWER_TIMEOUT) shouldBe true
            (System.nanoTime() - start) / 1_000_000 shouldBeLessThan DesktopSingleInstance.ANSWER_TIMEOUT.inWholeMilliseconds
            shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
        }
        dripper.join(5_000)
    }

    @Test
    fun `a second start logs under the single-instance tag`() {
        val dataDir = folder("data")
        primary(dataDir)
        val lines = mutableListOf<Pair<String, String>>()
        val previous = DesktopLog.sink
        DesktopLog.sink = { _, tag, message -> synchronized(lines) { lines += tag to message } }

        try {
            shouldThrow<Exit> { DesktopSingleInstance.ensure(dataDir, exit = { throw Exit(it) }) }.code shouldBe 0
        } finally {
            DesktopLog.sink = previous
        }

        synchronized(lines) { lines.single { "already runs" in it.second }.first } shouldBe "SingleInstance"
    }

    @Test
    fun `closing the instance frees the folder and removes the port file`() {
        val dataDir = folder("data")
        val instance = primary(dataDir)

        instance.close()
        instances -= instance

        Files.exists(dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)) shouldBe false
        primary(dataDir)
    }

    @Test
    fun `with a folder that cannot be locked a second start signals the running instance and exits with code 0`() {
        val dataDir = folder("data")
        val shown = Semaphore(0)
        val running = primary(dataDir, tryLock = SingleInstanceChild.unlockable)
        running.lockUnsupported shouldBe true
        running.onShowRequest = { shown.release() }

        val second = startChild(dataDir, unlockable = true)

        second.process.waitFor(CHILD_TIMEOUT_S, TimeUnit.SECONDS) shouldBe true
        second.process.exitValue() shouldBe 0
        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `with a folder that cannot be locked a stale port file is taken over`() {
        val dataDir = folder("data")
        val portFile = dataDir.toPath().resolve(DesktopSingleInstance.PORT_FILE)
        val closedPort = ServerSocket(0, 1, InstanceSignal.loopback).use { it.localPort }
        val stale = InstancePortFile.Endpoint(closedPort, InstanceSignal.newToken())
        InstancePortFile.write(portFile, stale)

        val instance = primary(dataDir, tryLock = SingleInstanceChild.unlockable)

        instance.lockUnsupported shouldBe true
        val current = InstancePortFile.read(portFile).shouldNotBeNull()
        current shouldNotBe stale
        val shown = Semaphore(0)
        instance.onShowRequest = { shown.release() }
        val second = startChild(dataDir, unlockable = true)
        second.process.waitFor(CHILD_TIMEOUT_S, TimeUnit.SECONDS) shouldBe true
        second.process.exitValue() shouldBe 0
        shown.tryAcquire(5, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `a folder that cannot be locked logs a warning on every start`() {
        val dataDir = folder("data")
        val lines = mutableListOf<String>()
        val previous = DesktopLog.sink
        DesktopLog.sink = { _, tag, message -> synchronized(lines) { lines += "$tag: $message" } }
        try {
            val instance = primary(dataDir, tryLock = SingleInstanceChild.unlockable)
            instance.warnIfUnlockable()
            primary(folder("lockable")).warnIfUnlockable()
        } finally {
            DesktopLog.sink = previous
        }

        synchronized(lines) { lines.filter { "cannot be locked" in it } }.size shouldBe 2
    }

    private class Exit(val code: Int) : RuntimeException()

    private fun folder(name: String): File = File(tempDir, name).apply { mkdirs() }

    private fun primary(
        dataDir: File,
        readTimeoutMs: Long = 1_000,
        tryLock: (FileChannel) -> FileLock? = { it.tryLock() },
    ): DesktopSingleInstance {
        val outcome = DesktopSingleInstance.acquire(
            dataDir,
            requestReadTimeout = readTimeoutMs.milliseconds,
            tryLock = tryLock,
        )
        return outcome.shouldBeInstanceOf<DesktopSingleInstance.Outcome.Primary>().instance.also { instances += it }
    }

    /**
     * Sends [request] (then ends the stream when [endRequest]; otherwise the server has to time out) and returns the
     * answer, or `null` when the connection was closed without one.
     */
    private fun send(port: Int, request: ByteArray, endRequest: Boolean = true): String? = Socket().use { socket ->
        socket.connect(InetSocketAddress(InstanceSignal.loopback, port), 2_000)
        socket.soTimeout = 5_000
        try {
            socket.getOutputStream().apply {
                write(request)
                flush()
            }
            if (endRequest) socket.shutdownOutput()
        } catch (_: IOException) {
            // The server may close a too-long request before it was all sent
        }
        val answer = try {
            socket.getInputStream().readAllBytes()
        } catch (_: IOException) {
            ByteArray(0)
        }
        answer.takeIf { it.isNotEmpty() }?.toString(Charsets.US_ASCII)
    }

    private class Child(val process: Process) {
        private val queue = LinkedBlockingQueue<String>()
        private val lines = mutableListOf<String>()
        private val reader = thread(isDaemon = true, name = "single instance child output") {
            process.inputStream.bufferedReader().forEachLine { queue.put(it) }
        }

        /**
         * The child's log (stderr), kept in memory: a log file in the test's temporary folder was still locked when
         * JUnit deleted it on Windows (CI run 46120905511).
         */
        private val errors = StringBuffer()

        init {
            thread(isDaemon = true, name = "single instance child log") {
                process.errorStream.bufferedReader().forEachLine { errors.append(it).append('\n') }
            }
        }

        /** What an exited child printed that was not awaited yet. */
        fun remainingOutput(): List<String> {
            reader.join(TimeUnit.SECONDS.toMillis(CHILD_TIMEOUT_S))
            return buildList { queue.drainTo(this) }
        }

        fun awaitLine(expected: String) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CHILD_TIMEOUT_S)
            while (true) {
                val line = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                    ?: error("The child did not print $expected (printed $lines; its log:\n$errors)")
                lines += line
                if (line == expected) return
            }
        }

        fun kill() {
            process.destroyForcibly()
            process.waitFor(CHILD_TIMEOUT_S, TimeUnit.SECONDS)
        }
    }

    /** Starts [SingleInstanceChild] on [dataDir] in a new JVM with this test's class path (through an argument file). */
    private fun startChild(dataDir: File, unlockable: Boolean = false, open: String? = null): Child {
        val index = children.size
        val argFile = File(tempDir, "child-$index.args")
        val classPath = System.getProperty("java.class.path").replace("\\", "\\\\").replace("\"", "\\\"")
        argFile.writeText("-cp\n\"$classPath\"\n")
        val java = File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(
            java,
            "-Djava.awt.headless=true",
            "@${argFile.path}",
            SingleInstanceChild::class.java.name,
            dataDir.path,
            *listOfNotNull(
                SingleInstanceChild.UNLOCKABLE.takeIf { unlockable },
                open?.let { SingleInstanceChild.OPEN + it },
            ).toTypedArray(),
        ).start()
        return Child(process).also { children += it }
    }

    private companion object {
        const val CHILD_TIMEOUT_S = 30L
        const val REDIRECT = "komikku://myanimelist-auth?code=def50200a1&state=x"
    }
}
