package app.komikku.desktop.network

import android.app.Application
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.DesktopPreferenceStore
import java.io.File

/**
 * REVIEW_STEP_TEXT_CLASSES.md finding 4: pins the desktop seam over `master`'s `NetworkHelper` (its `open val client`,
 * UPSTREAM_AUDIT.md) against the three regressions a merge of `master` could bring silently:
 * (a) `master` reading `client` while it is constructed (the override's delegate would still be null: an NPE at
 * start-up); (b) a new client built from `clientBuilder()` past `client` (it would bypass the desktop log);
 * (c) `master`'s own `HttpLoggingInterceptor` added as well (it writes `Authorization` and cookies in clear text).
 */
class DesktopNetworkHelperSeamTest {

    @TempDir
    lateinit var dir: File

    private val clients = mutableListOf<OkHttpClient>()

    @AfterEach
    fun close() = clients.forEach { it.cache?.close() }

    private fun helpers(): Pair<NetworkHelper, NetworkHelper> {
        val application = Application(dir.resolve("data"))
        val preferences = NetworkPreferences(DesktopPreferenceStore(dir.resolve("preferences.json")))
        // (a): constructing the subclass must not read `client`
        return (NetworkHelper(application, preferences) to DesktopNetworkHelper(application, preferences))
            .also { (master, desktop) -> clients += listOf(master.client, desktop.client) }
    }

    @Test
    fun `the desktop client keeps master's interceptors and adds only the refusal and the desktop log`() {
        val (master, desktop) = helpers()
        desktop.client.interceptors.map { it.javaClass } shouldContainExactly
            listOf(RequestRefusal.javaClass) + master.client.interceptors.map { it.javaClass }
        // (c)
        desktop.client.networkInterceptors.filterIsInstance<DesktopHttpLog>().size shouldBe 1
        desktop.client.networkInterceptors.filterIsInstance<HttpLoggingInterceptor>().size shouldBe 0
        desktop.client.networkInterceptors.size shouldBe master.client.networkInterceptors.size + 1
        // Master's cookie jar (the helper's own instance), and a cache, which DesktopModules closes through `client`
        (desktop.client.cookieJar === desktop.cookieJar) shouldBe true
        (desktop.client.cache != null) shouldBe true
    }

    @Test
    fun `the Cloudflare client goes through the desktop client`() {
        val (_, desktop) = helpers()
        desktop.cloudflareClient.networkInterceptors.filterIsInstance<DesktopHttpLog>().size shouldBe 1
        desktop.cloudflareClient.interceptors.first() shouldBe RequestRefusal
    }

    @Test
    fun `master builds no other client than the ones the desktop log covers or desktop does not call`() {
        // (b): `clientWithTimeOut` is used only by `downloadFileWithResume`, which desktop does not call. A new member
        // here must be checked: does it bypass the desktop log, and does desktop call it?
        NetworkHelper::class.java.declaredMethods
            .filter { it.returnType == OkHttpClient::class.java || it.returnType == OkHttpClient.Builder::class.java }
            // Not the bodies of `lazy` blocks (`client_delegate$lambda$…`), which build `client` itself
            .filterNot { "\$lambda" in it.name }
            .map { it.name.substringBefore('$') }
            .distinct() shouldContainExactlyInAnyOrder listOf("getClient", "getCloudflareClient", "clientBuilder", "clientWithTimeOut")
    }
}
