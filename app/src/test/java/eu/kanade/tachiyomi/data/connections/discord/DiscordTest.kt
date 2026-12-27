// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class DiscordTest {

    private lateinit var discord: Discord

    @BeforeEach
    fun setup() {
        // InMemoryPreferenceStore doesn't keep values between getString() calls
        val strings = mutableMapOf<String, InMemoryPreference<String>>()
        // Relaxed: Komikku's ConnectionsPreferences builds every preference when it is created
        val preferenceStore = mockk<PreferenceStore>(relaxed = true) {
            every { getString(any(), any()) } answers {
                strings.getOrPut(firstArg()) { InMemoryPreference(firstArg(), null, secondArg()) }
            }
        }

        // Singletons can't be replaced, so every test needs its own scope
        Injekt = InjektScope(DefaultRegistrar())
        Injekt.addSingleton(ConnectionsPreferences(preferenceStore))
        Injekt.addSingleton(mockk<NetworkHelper>())
        Injekt.addSingleton<Json>(Json)

        discord = Discord(1L)
        discord.saveCredentials("Discord", "Logged In")
    }

    @Test
    fun `removing the active account activates another saved account`() {
        addAccounts("a", "b", "c")

        discord.removeAccount("c") shouldBe true

        discord.getAccounts().map { it.id to it.isActive } shouldBe listOf("a" to true, "b" to false)
        token() shouldBe "token-a"
        discord.isLogged shouldBe true
        discord.getUsername() shouldBe "Discord"
    }

    @Test
    fun `removing the last account logs out`() {
        addAccounts("a")

        discord.removeAccount("a") shouldBe true

        discord.getAccounts().shouldBeEmpty()
        token() shouldBe ""
        discord.isLogged shouldBe false
        discord.getUsername() shouldBe ""
        discord.getPassword() shouldBe ""
    }

    @Test
    fun `removing an inactive account keeps the active one`() {
        addAccounts("a", "b")

        discord.removeAccount("a") shouldBe false

        discord.getAccounts().map { it.id to it.isActive } shouldBe listOf("b" to true)
        token() shouldBe "token-b"
        discord.getUsername() shouldBe "Discord"
    }

    @Test
    fun `removing an account replaces the token of an active account removed by an older version`() {
        addAccounts("a", "b", "c")
        removeLikeOlderVersions("c")

        discord.removeAccount("a") shouldBe true

        discord.getAccounts().map { it.id to it.isActive } shouldBe listOf("b" to true)
        token() shouldBe "token-b"
        discord.getUsername() shouldBe "Discord"
    }

    @Test
    fun `removing the last account logs out an active account removed by an older version`() {
        addAccounts("a", "b")
        removeLikeOlderVersions("b")

        discord.removeAccount("a") shouldBe true

        discord.getAccounts().shouldBeEmpty()
        token() shouldBe ""
        discord.isLogged shouldBe false
        discord.getUsername() shouldBe ""
    }

    /** Only drops the account from the list, its token stays in use. */
    private fun removeLikeOlderVersions(id: String) {
        val remaining = discord.getAccounts().filter { it.id != id }
        discord.connectionsPreferences.discordAccounts.set(Json.encodeToString(remaining))
    }

    /** Every added account becomes the active one, like after a login. */
    private fun addAccounts(vararg ids: String) {
        ids.forEach {
            discord.addAccount(DiscordAccount(id = it, username = it, token = "token-$it", isActive = true))
        }
    }

    private fun token() = discord.connectionsPreferences.connectionsToken(discord).get()
}
// KMK <--
