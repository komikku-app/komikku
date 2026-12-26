package eu.kanade.tachiyomi.network

import io.kotest.matchers.shouldBe
import okhttp3.Dns
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.UnknownHostException
import kotlin.concurrent.thread

// KMK -->
@Execution(ExecutionMode.CONCURRENT)
class WebViewProxyTest {

    private val ipv4a = InetAddress.getByAddress("site", byteArrayOf(1, 1, 1, 1))
    private val ipv4b = InetAddress.getByAddress("site", byteArrayOf(2, 2, 2, 2))
    private val ipv6a = InetAddress.getByAddress("site", ByteArray(16) { if (it == 15) 1 else 0x20 })
    private val ipv6b = InetAddress.getByAddress("site", ByteArray(16) { if (it == 15) 2 else 0x20 })

    @Test
    fun `Addresses OkHttp hasn't used are interleaved, IPv6 first`() {
        listOf(ipv4a, ipv4b, ipv6a, ipv6b).orderLikeOkHttp(null) shouldBe listOf(ipv6a, ipv4a, ipv6b, ipv4b)
    }

    @Test
    fun `The family OkHttp used comes first, its address at the head`() {
        listOf(ipv4a, ipv4b, ipv6a, ipv6b).orderLikeOkHttp(ipv4b) shouldBe listOf(ipv4b, ipv4a, ipv6a, ipv6b)
        listOf(ipv4a, ipv4b, ipv6a, ipv6b).orderLikeOkHttp(ipv6b) shouldBe listOf(ipv6b, ipv6a, ipv4a, ipv4b)
    }

    @Test
    fun `A CONNECT tunnel relays both ways`() {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { echoServer ->
            thread(isDaemon = true) {
                echoServer.accept().use { socket ->
                    val input = socket.getInputStream()
                    val output = socket.getOutputStream()
                    val buffer = ByteArray(1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }

            withProxy(allowAnyTarget = true) { proxyPort ->
                Socket("127.0.0.1", proxyPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(
                        "CONNECT 127.0.0.1:${echoServer.localPort} HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray(),
                    )
                    client.getInputStream().readHead() shouldBe "HTTP/1.1 200 Connection established"

                    client.getOutputStream().write("hello".toByteArray())
                    String(client.getInputStream().readNBytes(5)) shouldBe "hello"
                }
            }
        }
    }

    @Test
    fun `Anything but CONNECT is refused`() {
        withProxy { proxyPort ->
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 5_000
                client.getOutputStream().write("GET http://example.org/ HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
                client.getInputStream().readHead() shouldBe "HTTP/1.1 405 Method Not Allowed"
            }
        }
    }

    @Test
    fun `A target that can't be resolved is a bad gateway`() {
        val dns = Dns { throw UnknownHostException(it) }
        withProxy(dns) { proxyPort ->
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 5_000
                client.getOutputStream().write("CONNECT nowhere.invalid:443 HTTP/1.1\r\n\r\n".toByteArray())
                client.getInputStream().readHead() shouldBe "HTTP/1.1 502 Bad Gateway"
            }
        }
    }

    @Test
    fun `Targets on the device are refused`() {
        val dns = Dns { listOf(InetAddress.getByName("127.0.0.1")) }
        withProxy(dns) { proxyPort ->
            listOf("127.0.0.1:$proxyPort", "[::1]:443", "169.254.1.1:443", "localhost.example:443").forEach { target ->
                Socket("127.0.0.1", proxyPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write("CONNECT $target HTTP/1.1\r\n\r\n".toByteArray())
                    client.getInputStream().readHead() shouldBe "HTTP/1.1 403 Forbidden"
                }
            }
        }
    }

    @Test
    fun `Connections over the limit are closed until one is free again`() {
        TunnelServer(dns = { Dns.SYSTEM }, okHttpAddress = { null }, maxConnections = 1).use { server ->
            val port = server.address.substringAfterLast(':').toInt()
            // Sends no request, so it holds the only connection
            Socket("127.0.0.1", port).use {
                connectAndReadStatus(port) shouldBe ""
            }

            // The server notices the closed connection a moment later
            val status = generateSequence { connectAndReadStatus(port) }
                .onEach { if (it.isEmpty()) Thread.sleep(20) }
                .take(100)
                .firstOrNull { it.isNotEmpty() }
            status shouldBe "HTTP/1.1 405 Method Not Allowed"
        }
    }

    @Test
    fun `A finished tunnel frees its connection`() {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { site ->
            // Closes each connection right away
            thread(isDaemon = true) {
                runCatching { while (true) site.accept().close() }
            }

            TunnelServer(
                dns = { Dns.SYSTEM },
                okHttpAddress = { null },
                isAllowedTarget = { true },
                maxConnections = 1,
            ).use { server ->
                val port = server.address.substringAfterLast(':').toInt()
                val target = "CONNECT 127.0.0.1:${site.localPort} HTTP/1.1"
                repeat(3) {
                    val status = generateSequence { connectAndReadStatus(port, target) }
                        .onEach { if (it.isEmpty()) Thread.sleep(20) }
                        .take(100)
                        .firstOrNull { it.isNotEmpty() }
                    status shouldBe "HTTP/1.1 200 Connection established"
                }
            }
        }
    }

    /** The status line of the answer to [request], or an empty string if the connection was closed without one. */
    private fun connectAndReadStatus(port: Int, request: String = "GET / HTTP/1.1"): String = try {
        Socket("127.0.0.1", port).use { client ->
            client.soTimeout = 5_000
            client.getOutputStream().write("$request\r\n\r\n".toByteArray())
            client.getInputStream().readHead()
        }
    } catch (_: SocketException) {
        // Closed before the request was written or read
        ""
    }

    private fun withProxy(dns: Dns = Dns.SYSTEM, allowAnyTarget: Boolean = false, block: (port: Int) -> Unit) {
        val server = if (allowAnyTarget) {
            TunnelServer(dns = { dns }, okHttpAddress = { null }, isAllowedTarget = { true })
        } else {
            TunnelServer(dns = { dns }, okHttpAddress = { null })
        }
        server.use {
            block(server.address.substringAfterLast(':').toInt())
        }
    }

    private fun InputStream.readHead(): String {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val byte = read()
            if (byte < 0) break
            head.append(byte.toChar())
        }
        return head.toString().substringBefore("\r\n")
    }
}
// KMK <--
