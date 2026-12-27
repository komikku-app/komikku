package eu.kanade.tachiyomi.util.system

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

// KMK -->
@Execution(ExecutionMode.CONCURRENT)
class ClientHintDeviceTest {

    private val webKit = "AppleWebKit/537.36 (KHTML, like Gecko)"

    @Test
    fun `An Android phone is mobile and a tablet is not`() {
        val phone = ClientHintDevice("Android", "", isMobile = true)
        val tablet = ClientHintDevice("Android", "", isMobile = false)

        ClientHintDevice.of("Mozilla/5.0 (Linux; Android 10; K) $webKit Chrome/149.0.0.0 Mobile Safari/537.36") shouldBe phone
        ClientHintDevice.of("Mozilla/5.0 (Android 14; Mobile; rv:146.0) Gecko/146.0 Firefox/146.0") shouldBe phone
        ClientHintDevice.of("Mozilla/5.0 (Linux; Android 10; K) $webKit Chrome/149.0.0.0 Safari/537.36") shouldBe tablet
        tablet.isDesktop shouldBe false
    }

    @Test
    fun `Desktop user agents get their own platform`() {
        val expected = mapOf(
            "Windows NT 10.0; Win64; x64" to ClientHintDevice("Windows", "10.0.0", isMobile = false),
            "Macintosh; Intel Mac OS X 10_15_7" to ClientHintDevice("macOS", "10.15.7", isMobile = false),
            "X11; CrOS x86_64 14541.0.0" to ClientHintDevice("Chrome OS", "14541.0.0", isMobile = false),
            "X11; Linux x86_64" to ClientHintDevice("Linux", "", isMobile = false),
        )

        expected.forEach { (system, device) ->
            ClientHintDevice.of("Mozilla/5.0 ($system) $webKit Chrome/149.0.0.0 Safari/537.36") shouldBe device
            device.isDesktop shouldBe true
        }
    }

    @Test
    fun `An iPhone is not a Mac`() {
        val device = ClientHintDevice.of(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) " +
                "Version/18.5 Mobile/15E148 Safari/604.1",
        )

        device shouldBe ClientHintDevice("iOS", "", isMobile = true)
        device?.isDesktop shouldBe false
    }

    @Test
    fun `A user agent without a platform keeps the device's hints`() {
        ClientHintDevice.of("okhttp/5.5.1") shouldBe null
        ClientHintDevice.of("") shouldBe null
    }
}
// KMK <--
