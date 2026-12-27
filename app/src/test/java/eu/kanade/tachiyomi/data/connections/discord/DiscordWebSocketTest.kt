// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import android.util.Log
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DiscordWebSocketTest {

    private val sockets = mutableListOf<FakeWebSocket>()
    private val rejections = mutableListOf<Int>()

    @Test
    fun `identifies, sends heartbeats and the activity set while connecting`() = runTest {
        val discord = discordWebSocket()
        discord.sendActivity(Presence(status = "first"))
        discord.sendActivity(Presence(status = "second"))
        sockets.single().sent.shouldBeEmpty()

        sockets.single().hello()
        sockets.single().identifies() shouldBe 1
        sockets.single().ready()
        sockets.single().presences().single() shouldContain "second"

        wait(HEARTBEAT_INTERVAL)
        sockets.single().heartbeats() shouldBe 1
        sockets.single().heartbeatAck()
        wait(HEARTBEAT_INTERVAL)
        sockets.single().heartbeats() shouldBe 2

        discord.close()
    }

    @Test
    fun `a closed instance ignores a late failure`() = runTest {
        val discord = discordWebSocket()

        discord.close()
        sockets.single().fail()
        wait(1.hours)

        sockets shouldHaveSize 1
        sockets.single().sent.shouldBeEmpty()
        sockets.single().closeCode shouldBe 1000
    }

    @Test
    fun `closing goes offline and ends the session`() = runTest {
        val discord = discordWebSocket()
        sockets.single().connect()

        discord.close()

        sockets.single().presences().single() shouldContain "\"status\":\"offline\""
        sockets.single().closeCode shouldBe 1000
    }

    @Test
    fun `a closed instance neither identifies nor sends heartbeats`() = runTest {
        val discord = discordWebSocket()
        sockets.single().connect()

        discord.close()
        val sentBefore = sockets.single().sent.size
        sockets.single().connect()
        discord.sendActivity(Presence())
        wait(1.hours)

        sockets.single().sent shouldHaveSize sentBefore
    }

    @Test
    fun `closing cancels a pending reconnect`() = runTest {
        val discord = discordWebSocket()
        sockets.single().fail()

        discord.close()
        wait(1.hours)

        sockets shouldHaveSize 1
    }

    @Test
    fun `failures reconnect after a growing delay that resets once the connection is stable`() = runTest {
        val discord = discordWebSocket()

        listOf(5, 10, 20, 40, 60, 60).forEachIndexed { index, seconds ->
            sockets.last().fail()
            wait(seconds.seconds - 1.milliseconds)
            sockets shouldHaveSize index + 1
            wait(1.milliseconds)
            sockets shouldHaveSize index + 2
        }

        sockets.last().connect()
        sockets.last().heartbeatAck()
        sockets.last().fail()
        wait(5.seconds)
        sockets shouldHaveSize 8

        discord.close()
    }

    @Test
    fun `the delay keeps growing when Discord closes right after connecting`() = runTest {
        val discord = discordWebSocket()
        discord.sendActivity(Presence())

        listOf(5, 10, 20).forEachIndexed { index, seconds ->
            sockets.last().connect()
            sockets.last().closeFromServer(4002)
            wait(seconds.seconds - 1.milliseconds)
            sockets shouldHaveSize index + 1
            wait(1.milliseconds)
            sockets shouldHaveSize index + 2
        }

        discord.close()
    }

    @ParameterizedTest
    @ValueSource(ints = [1000, 1001, 1005, 4000, 4003, 4009])
    fun `a temporary close reconnects and restores the activity`(code: Int) = runTest {
        val discord = discordWebSocket()
        sockets.single().connect()
        discord.sendActivity(Presence(status = "watching"))

        sockets.single().closeFromServer(code)
        sockets.single().closeCode shouldBe 1000
        // The end of the old connection must not start a second one
        sockets.single().fail()
        wait(5.seconds)

        sockets shouldHaveSize 2
        sockets.last().connect()
        sockets.last().identifies() shouldBe 1
        sockets.last().presences().single() shouldContain "watching"
        // No heartbeat left from the old connection
        wait(HEARTBEAT_INTERVAL)
        sockets.first().heartbeats() shouldBe 0
        sockets.last().heartbeats() shouldBe 1
        rejections.shouldBeEmpty()

        discord.close()
    }

    @Test
    fun `reconnects when a heartbeat is not answered`() = runTest {
        val discord = discordWebSocket()
        sockets.single().connect()
        wait(HEARTBEAT_INTERVAL)
        sockets.single().heartbeatAck()

        wait(HEARTBEAT_INTERVAL * 2 - 1.milliseconds)
        sockets.single().heartbeats() shouldBe 2
        sockets.single().closeCode shouldBe null
        wait(1.milliseconds)
        sockets.single().closeCode shouldBe 1000
        wait(5.seconds)

        sockets shouldHaveSize 2
        discord.close()
    }

    @Test
    fun `answers a heartbeat request at once and expects an answer too`() = runTest {
        val discord = discordWebSocket()
        sockets.single().connect()

        sockets.single().receive("""{"t":null,"s":null,"op":1,"d":null}""")
        wait(Duration.ZERO)
        sockets.single().heartbeats() shouldBe 1
        wait(HEARTBEAT_INTERVAL)
        sockets.single().closeCode shouldBe 1000

        discord.close()
    }

    /** 7 asks to reconnect, 9 means the session is invalid. */
    @ParameterizedTest
    @ValueSource(ints = [7, 9])
    fun `starts a new session later when Discord asks for it`(op: Int) = runTest {
        val discord = discordWebSocket()
        sockets.single().hello()

        sockets.single().receive("""{"t":null,"s":null,"op":$op,"d":false}""")
        sockets.single().identifies() shouldBe 1
        sockets.single().closeCode shouldBe 1000
        wait(5.seconds - 1.milliseconds)
        sockets shouldHaveSize 1
        wait(1.milliseconds)

        sockets shouldHaveSize 2
        discord.close()
    }

    @ParameterizedTest
    @ValueSource(ints = [4004, 4010, 4011, 4012, 4013, 4014])
    fun `a fatal close stops for good and is reported once`(code: Int) = runTest {
        val discord = discordWebSocket()
        sockets.single().hello()

        sockets.single().closeFromServer(code)
        sockets.single().closeFromServer(code)
        sockets.single().fail()
        discord.sendActivity(Presence())
        wait(1.hours)

        sockets shouldHaveSize 1
        sockets.single().heartbeats() shouldBe 0
        rejections shouldContainExactly listOf(code)
    }

    @Test
    fun `a fatal close after closing is not reported`() = runTest {
        val discord = discordWebSocket()

        discord.close()
        sockets.single().closeFromServer(4004)

        rejections.shouldBeEmpty()
    }

    private fun TestScope.discordWebSocket() = DiscordWebSocketImpl(
        token = "token",
        onRejected = { rejections += it },
        webSocketFactory = { request, listener -> FakeWebSocket(request, listener).also { sockets += it } },
        dispatcher = StandardTestDispatcher(testScheduler),
    )

    private fun TestScope.wait(duration: Duration) {
        // Start what was just launched, so its delay counts from now
        runCurrent()
        advanceTimeBy(duration)
        runCurrent()
    }

    private class FakeWebSocket(
        private val request: Request,
        private val listener: WebSocketListener,
    ) : WebSocket {
        val sent = mutableListOf<String>()
        var closeCode: Int? = null

        fun receive(text: String) = listener.onMessage(this, text)

        fun hello() = receive(
            """{"t":null,"s":null,"op":10,"d":{"heartbeat_interval":${HEARTBEAT_INTERVAL.inWholeMilliseconds}}}""",
        )

        fun ready() = receive("""{"t":"READY","s":1,"op":0,"d":{}}""")

        fun heartbeatAck() = receive("""{"t":null,"s":null,"op":11,"d":null}""")

        fun connect() {
            hello()
            ready()
        }

        fun fail() = listener.onFailure(this, IOException("Unable to resolve host"), null)

        fun closeFromServer(code: Int) = listener.onClosing(this, code, "")

        fun heartbeats() = sent.count { it.startsWith("{\"op\":1,") }
        fun identifies() = sent.count { it.startsWith("{\"op\":2,") }
        fun presences() = sent.filter { it.startsWith("{\"op\":3,") }

        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String) = (closeCode == null).also { if (it) sent += text }
        override fun send(bytes: ByteString) = error("Not used")
        override fun close(code: Int, reason: String?) = (closeCode == null).also { if (it) closeCode = code }
        override fun cancel() = Unit
    }

    private companion object {
        val HEARTBEAT_INTERVAL = 41.seconds

        // XLog isn't set up in unit tests, so the socket's logs fall back to android.util.Log. Initializing XLog
        // instead would last for the whole test JVM and break the tests that check that fallback.
        @JvmStatic
        @BeforeAll
        fun disableLogs() {
            mockkStatic(Log::class)
            every { Log.getStackTraceString(any()) } returns ""
            every { Log.println(any(), any(), any()) } returns 0
        }

        @JvmStatic
        @AfterAll
        fun restoreLogs() = unmockkStatic(Log::class)
    }
}
// KMK <--
