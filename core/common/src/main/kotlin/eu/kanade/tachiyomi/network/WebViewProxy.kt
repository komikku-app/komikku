package eu.kanade.tachiyomi.network

import android.app.Application
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import exh.log.xLogE
import okhttp3.Dns
import okhttp3.Interceptor
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

// KMK -->
/**
 * Makes the app's WebViews reach sites from the same IP address as OkHttp while a WebView that can solve a Cloudflare
 * challenge is open.
 *
 * Cloudflare only accepts a `cf_clearance` from the IP address it was issued to. On a network with both IPv4 and IPv6
 * the device has an address of each, and the WebView and OkHttp choose between them their own way, so they can reach
 * the same site from different ones: the WebView's HTTP/3 (QUIC) has been seen going over IPv4 while OkHttp used IPv6.
 * The WebView then solves the challenge from one address and the source's requests send the clearance from the other,
 * and keep getting the challenge.
 *
 * While held, this routes the WebViews' HTTPS traffic through a local HTTP CONNECT proxy that connects to each host
 * over the address family OkHttp last used for it. Chromium only uses QUIC on direct connections, so it can't go
 * around the proxy. The proxy only relays bytes: TLS stays Chromium's, end to end.
 *
 * The proxy override applies to every WebView of the app, so it's only set while someone holds it. It isn't set when
 * the system has a proxy: OkHttp and the WebView both use that one then, and reach sites from the same address.
 */
object WebViewProxy {

    private const val READY_TIMEOUT_MS = 5_000L

    // How long the tunnels already open may run once the proxy is no longer used for new ones
    private const val TUNNEL_GRACE_MS = 30_000L

    private const val MAX_RECORDED_HOSTS = 256

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { mainHandler.post(it) }

    // Only touched on the main thread
    private val holders = mutableSetOf<Holder>()
    private var server: TunnelServer? = null
    private var isReady = false

    // The address OkHttp last connected to directly, for the hosts it used most recently
    private val okHttpAddresses: MutableMap<String, InetAddress> = Collections.synchronizedMap(
        object : LinkedHashMap<String, InetAddress>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, InetAddress>?) =
                size > MAX_RECORDED_HOSTS
        },
    )

    /**
     * A network interceptor that records the address of each direct connection OkHttp makes, for the proxy to use the
     * same address family.
     */
    val okHttpAddressRecorder = Interceptor { chain ->
        val route = chain.connection()?.route()
        val address = route?.socketAddress?.address
        if (route?.proxy?.type() == Proxy.Type.DIRECT && address != null) {
            okHttpAddresses[chain.request().url.host] = address
        }
        chain.proceed(chain.request())
    }

    /**
     * Holds the proxy until the returned [Closeable] is closed. [onReady] runs on the main thread once new WebView
     * requests go through the proxy, or go direct because the WebView can't use one, or after a timeout.
     */
    fun acquire(onReady: () -> Unit): Closeable {
        val holder = Holder(onReady)
        runOnMain {
            // Closed on the main thread before this ran, when there was nothing to release yet
            if (holder.isClosed) return@runOnMain
            holders += holder
            if (holders.size == 1) start()
            if (isReady) holder.notifyReady()
            mainHandler.postDelayed({ holder.notifyReady() }, READY_TIMEOUT_MS)
        }
        return holder
    }

    /**
     * Like [acquire], but blocks until the proxy is ready. Never call it on the main thread.
     */
    fun acquireBlocking(): Closeable {
        val latch = CountDownLatch(1)
        val holder = acquire { latch.countDown() }
        try {
            latch.await(READY_TIMEOUT_MS + 1_000L, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            holder.close()
            throw e
        }
        return holder
    }

    private fun release(holder: Holder) {
        if (holders.remove(holder) && holders.isEmpty()) stop()
    }

    private fun start() {
        isReady = false
        // Throws when no WebView is installed
        val isSupported = try {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        } catch (e: Throwable) {
            xLogE("Failed to check WebView proxy support", e)
            false
        }
        if (!isSupported || hasSystemProxy()) {
            markReady()
            return
        }

        val server = try {
            TunnelServer(
                dns = { Injekt.get<NetworkHelper>().client.dns },
                okHttpAddress = okHttpAddresses::get,
            )
        } catch (e: Exception) {
            xLogE("Failed to start the WebView proxy", e)
            markReady()
            return
        }
        this.server = server

        // Only HTTPS: Cloudflare challenges are served over it, and plain HTTP would need a forwarding proxy
        val config = ProxyConfig.Builder()
            .addProxyRule(server.address, ProxyConfig.MATCH_HTTPS)
            .build()
        try {
            ProxyController.getInstance().setProxyOverride(config, mainExecutor) {
                // A stop and a start may have happened before this override was applied
                if (this.server === server) markReady()
            }
        } catch (e: Exception) {
            xLogE("Failed to set the WebView proxy override", e)
            this.server = null
            server.close()
            markReady()
        }
    }

    private fun stop() {
        isReady = false
        val server = server ?: return
        this.server = null
        try {
            ProxyController.getInstance().clearProxyOverride(mainExecutor) {
                // Requests started before the override was cleared still go through the proxy, from WebViews that
                // don't hold it too, so let their tunnels finish
                server.stopAccepting()
                mainHandler.postDelayed({ server.close() }, TUNNEL_GRACE_MS)
            }
        } catch (e: Exception) {
            xLogE("Failed to clear the WebView proxy override", e)
            server.close()
        }
    }

    /**
     * Whether OkHttp may reach sites through a proxy. NetworkHelper sets none, so OkHttp follows the system's, like the
     * WebView does without an override. Any proxy the network has counts, whichever hosts it applies to, as a PAC
     * script or exclusion list can send some hosts through it and others direct.
     */
    private fun hasSystemProxy(): Boolean = try {
        val networkProxy = Injekt.get<Application>().getSystemService(ConnectivityManager::class.java)?.defaultProxy
        val hasNetworkProxy = networkProxy != null &&
            (!networkProxy.host.isNullOrEmpty() || networkProxy.pacFileUrl != Uri.EMPTY)
        hasNetworkProxy ||
            ProxySelector.getDefault()?.select(URI("https://example.com"))
                .orEmpty()
                .any { it.type() != Proxy.Type.DIRECT }
    } catch (e: Exception) {
        xLogE("Failed to check the system proxy", e)
        false
    }

    private fun markReady() {
        isReady = true
        // A holder may be closed, and removed, by its callback
        holders.toList().forEach { it.notifyReady() }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private class Holder(private val onReady: () -> Unit) : Closeable {
        private val closed = AtomicBoolean(false)
        val isClosed get() = closed.get()

        // Only touched on the main thread
        private var isNotified = false

        fun notifyReady() {
            if (isNotified || isClosed) return
            isNotified = true
            onReady()
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) runOnMain { release(this) }
        }
    }
}

/**
 * A minimal HTTP CONNECT proxy on the loopback interface that relays each tunnel between the WebView and the site.
 */
internal class TunnelServer(
    private val dns: () -> Dns,
    private val okHttpAddress: (host: String) -> InetAddress?,
    // Other apps on the device can reach the proxy too: don't let them reach the device itself through it
    private val isAllowedTarget: (InetAddress) -> Boolean = { !it.isOnDevice() },
    maxConnections: Int = MAX_CONNECTIONS,
) : Closeable {

    // IPv4, as a bare IPv6 address like ::1 is not a valid proxy rule
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName(LOOPBACK))
    private val sockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "WebViewProxy").apply { isDaemon = true }
    }

    // Other apps can connect too: without a limit, one could use up the app's threads and file descriptors
    private val freeConnections = Semaphore(maxConnections)

    val address: String = "$LOOPBACK:${serverSocket.localPort}"

    init {
        executor.execute(::acceptLoop)
    }

    private fun acceptLoop() {
        while (!serverSocket.isClosed) {
            val client = try {
                serverSocket.accept()
            } catch (_: IOException) {
                break
            }
            if (!freeConnections.tryAcquire()) {
                client.closeQuietly()
                continue
            }
            try {
                executor.execute {
                    try {
                        handle(client)
                    } finally {
                        freeConnections.release()
                    }
                }
            } catch (_: Exception) {
                // The executor was shut down
                freeConnections.release()
                client.closeQuietly()
                break
            }
        }
    }

    /** Serves a connection, and returns once both directions of its tunnel are done. */
    private fun handle(client: Socket) {
        sockets += client
        var upstream: Socket? = null
        try {
            client.soTimeout = HEADER_TIMEOUT_MS
            val (host, port) = client.getInputStream().readConnectTarget() ?: run {
                client.reply("405 Method Not Allowed")
                client.closeTracked()
                return
            }

            val addresses = resolve(host) ?: run {
                client.reply("502 Bad Gateway")
                client.closeTracked()
                return
            }
            val allowed = addresses.filter(isAllowedTarget)
            if (allowed.isEmpty()) {
                client.reply("403 Forbidden")
                client.closeTracked()
                return
            }
            val remote = connect(allowed, port) ?: run {
                client.reply("502 Bad Gateway")
                client.closeTracked()
                return
            }
            upstream = remote
            sockets += remote

            client.reply("200 Connection established")
            client.soTimeout = 0
            client.tcpNoDelay = true

            val tunnel = Tunnel(client, remote)
            val download = executor.submit { tunnel.relay(remote, client) }
            tunnel.relay(client, remote)
            download.get()
        } catch (_: Exception) {
            client.closeTracked()
            upstream?.closeTracked()
        }
    }

    private fun resolve(host: String): List<InetAddress>? = try {
        if (host.contains(':') || IPV4_REGEX.matches(host)) {
            // An IP literal: no lookup happens
            listOf(InetAddress.getByName(host))
        } else {
            dns().lookup(host).orderLikeOkHttp(okHttpAddress(host))
        }
    } catch (_: Exception) {
        null
    }

    private fun connect(addresses: List<InetAddress>, port: Int): Socket? {
        addresses.forEachIndexed { index, address ->
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                // Don't wait long on one family if the other may work, as OkHttp's fast fallback wouldn't
                val timeout = if (index < addresses.lastIndex) FALLBACK_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS
                socket.connect(InetSocketAddress(address, port), timeout)
                return socket
            } catch (_: IOException) {
                socket.closeQuietly()
            }
        }
        return null
    }

    /**
     * Relays one direction of a tunnel. Each side is closed once both directions are done, or at the first error.
     */
    private inner class Tunnel(private val client: Socket, private val upstream: Socket) {
        private val finished = AtomicInteger(0)

        fun relay(from: Socket, to: Socket) {
            try {
                val input = from.getInputStream()
                val output = to.getOutputStream()
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
                to.shutdownOutput()
                if (finished.incrementAndGet() == 2) closeBoth()
            } catch (_: IOException) {
                closeBoth()
            }
        }

        private fun closeBoth() {
            client.closeTracked()
            upstream.closeTracked()
        }
    }

    private fun Socket.reply(status: String) {
        getOutputStream().apply {
            write("HTTP/1.1 $status\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            flush()
        }
    }

    private fun Socket.closeTracked() {
        sockets -= this
        closeQuietly()
    }

    /**
     * Stops taking new tunnels, and lets the ones already open run until [close].
     */
    fun stopAccepting() {
        serverSocket.closeQuietly()
    }

    override fun close() {
        serverSocket.closeQuietly()
        sockets.forEach { it.closeQuietly() }
        sockets.clear()
        executor.shutdown()
    }

    companion object {
        private const val LOOPBACK = "127.0.0.1"

        // Well above the 32 connections Chromium opens to one proxy by default
        private const val MAX_CONNECTIONS = 128
        private const val HEADER_TIMEOUT_MS = 10_000
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val FALLBACK_CONNECT_TIMEOUT_MS = 3_000
        private const val MAX_HEADER_SIZE = 16 * 1024
        private const val BUFFER_SIZE = 16 * 1024
        private val IPV4_REGEX = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        /**
         * Reads a request head byte by byte, so that nothing past it is consumed, and returns the host and port of a
         * `CONNECT host:port HTTP/1.1` request, or null for anything else.
         */
        private fun InputStream.readConnectTarget(): Pair<String, Int>? {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val byte = read()
                if (byte < 0 || head.length >= MAX_HEADER_SIZE) return null
                head.append(byte.toChar())
            }

            val parts = head.substring(0, head.indexOf("\r\n")).split(' ')
            if (parts.size != 3 || parts[0] != "CONNECT") return null

            val authority = parts[1]
            val separator = authority.lastIndexOf(':')
            if (separator <= 0) return null
            val host = authority.substring(0, separator).removePrefix("[").removeSuffix("]")
            val port = authority.substring(separator + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return host to port
        }

        /**
         * Whether the address is the device's own or only reachable from its link. The WebView never needs the proxy
         * for those: Chromium already goes direct to loopback addresses.
         */
        private fun InetAddress.isOnDevice() =
            isLoopbackAddress || isAnyLocalAddress || isLinkLocalAddress || isMulticastAddress

        private fun Closeable.closeQuietly() {
            try {
                close()
            } catch (_: Exception) {
            }
        }
    }
}

/**
 * Orders the addresses so the connection is made over the address family OkHttp uses for the host: the one it
 * last connected to first, then the others of its family. For a host OkHttp hasn't connected to, the order is
 * OkHttp's fast fallback one: IPv6 and IPv4 interleaved, IPv6 first, which the lookup's own order can differ from.
 */
internal fun List<InetAddress>.orderLikeOkHttp(okHttpAddress: InetAddress?): List<InetAddress> {
    val (ipv6, ipv4) = partition { it is Inet6Address }
    val interleaved = buildList(size) {
        for (index in 0 until maxOf(ipv6.size, ipv4.size)) {
            ipv6.getOrNull(index)?.let(::add)
            ipv4.getOrNull(index)?.let(::add)
        }
    }
    if (okHttpAddress == null) return interleaved
    val isOkHttpIpv6 = okHttpAddress is Inet6Address
    return interleaved.sortedWith(
        compareBy({ it is Inet6Address != isOkHttpIpv6 }, { it != okHttpAddress }),
    )
}
// KMK <--
