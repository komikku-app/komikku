// KMK -->
package mihon.core.migration.migrations

import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.tachiyomi.data.connections.ConnectionsManager
import eu.kanade.tachiyomi.data.connections.discord.DiscordAccount
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mihon.core.migration.MigrationContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class DiscordAccountsPrivateKeyMigrationTest {

    private lateinit var oldPref: InMemoryPreference<String>
    private lateinit var newPref: InMemoryPreference<String>
    private lateinit var tokenPref: InMemoryPreference<String>

    @BeforeEach
    fun setup() {
        oldPref = InMemoryPreference("discord_accounts", null, "")
        newPref = InMemoryPreference("__PRIVATE_discord_accounts", null, "")
        tokenPref = InMemoryPreference("__PRIVATE_connection_token_201", null, "")
        // Relaxed: Komikku's ConnectionsPreferences builds every preference when it is created
        val preferenceStore = mockk<PreferenceStore>(relaxed = true) {
            every { getString("discord_accounts", any()) } returns oldPref
            every { getString("__PRIVATE_discord_accounts", any()) } returns newPref
            every { getString("__PRIVATE_connection_token_201", any()) } returns tokenPref
        }

        // Singletons can't be replaced, so every test needs its own scope
        Injekt = InjektScope(DefaultRegistrar())
        Injekt.addSingleton<PreferenceStore>(preferenceStore)
        Injekt.addSingleton(ConnectionsPreferences(preferenceStore))
        Injekt.addSingleton<Json>(Json)
        Injekt.addSingleton(ConnectionsManager())
    }

    @Test
    fun `moves the accounts and deletes the old key`() = runTest {
        val accounts = listOf(account("a"), account("b", isActive = true))
        oldPref.set(Json.encodeToString(accounts))

        migrate() shouldBe true

        newAccounts() shouldBe accounts
        oldPref.isSet() shouldBe false
    }

    @Test
    fun `does nothing without saved accounts`() = runTest {
        migrate() shouldBe false

        newPref.isSet() shouldBe false
    }

    @Test
    fun `keeps the accounts of both keys when the new one is already filled`() = runTest {
        oldPref.set(Json.encodeToString(listOf(account("a", isActive = true), account("b", token = "old"))))
        newPref.set(Json.encodeToString(listOf(account("b", token = "new"), account("c", isActive = true))))

        migrate() shouldBe true

        newAccounts() shouldBe listOf(
            account("b", token = "new"),
            account("c", isActive = true),
            account("a", isActive = false),
        )
        oldPref.isSet() shouldBe false
    }

    @Test
    fun `the logged in account stays active when the new list is from another device`() = runTest {
        tokenPref.set("token-a")
        oldPref.set(Json.encodeToString(listOf(account("a", isActive = true))))
        newPref.set(Json.encodeToString(listOf(account("b", isActive = true))))

        migrate() shouldBe true

        newAccounts() shouldBe listOf(account("b", isActive = false), account("a", isActive = true))
    }

    @Test
    fun `the logged in account keeps its token when both lists have it`() = runTest {
        tokenPref.set("here")
        oldPref.set(Json.encodeToString(listOf(account("a", token = "here", isActive = true))))
        newPref.set(
            Json.encodeToString(listOf(account("a", token = "other device"), account("b", isActive = true))),
        )

        migrate() shouldBe true

        newAccounts() shouldBe listOf(account("a", token = "here", isActive = true), account("b", isActive = false))
    }

    @Test
    fun `an account without a token doesn't become active when logged out`() = runTest {
        oldPref.set(Json.encodeToString(listOf(account("a", token = ""), account("b", isActive = true))))
        newPref.set(Json.encodeToString(listOf(account("a", token = "token-a"))))

        migrate() shouldBe true

        newAccounts() shouldBe listOf(account("a", isActive = false), account("b", isActive = true))
    }

    @Test
    fun `an unreadable old list doesn't replace the new one`() = runTest {
        oldPref.set("not json")
        newPref.set(Json.encodeToString(listOf(account("a"))))

        migrate() shouldBe true

        newAccounts() shouldBe listOf(account("a"))
        oldPref.isSet() shouldBe false
    }

    private suspend fun migrate() = DiscordAccountsPrivateKeyMigration()(MigrationContext(dryrun = false))

    private fun newAccounts() = Json.decodeFromString<List<DiscordAccount>>(newPref.get())

    private fun account(id: String, token: String = "token-$id", isActive: Boolean = false) =
        DiscordAccount(id = id, username = id, token = token, isActive = isActive)
}
// KMK <--
