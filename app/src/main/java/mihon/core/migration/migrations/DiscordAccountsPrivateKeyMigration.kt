// KMK -->
package mihon.core.migration.migrations

import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.connections.service.ConnectionsPreferences.Companion.LEGACY_DISCORD_ACCOUNTS_KEY
import eu.kanade.tachiyomi.data.connections.ConnectionsManager
import eu.kanade.tachiyomi.data.connections.discord.DiscordAccount
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.core.common.preference.PreferenceStore

/**
 * Moves the saved Discord accounts, which contain login tokens, to a private preference key so that they are left out
 * of backups and syncs without private settings.
 */
class DiscordAccountsPrivateKeyMigration : Migration {
    override val version = 83f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean {
        val preferenceStore = migrationContext.get<PreferenceStore>() ?: return false
        val connectionsPreferences = migrationContext.get<ConnectionsPreferences>() ?: return false
        val connectionsManager = migrationContext.get<ConnectionsManager>() ?: return false
        val json = migrationContext.get<Json>() ?: return false

        val oldPref = preferenceStore.getString(LEGACY_DISCORD_ACCOUNTS_KEY, "")
        if (!oldPref.isSet()) return false

        val newPref = connectionsPreferences.discordAccounts
        // The new key can be filled before this runs: by a preview build, which doesn't migrate while the version code
        // stays the same, or by a restore or sync
        if (newPref.isSet()) {
            val activeToken = connectionsPreferences.connectionsToken(connectionsManager.discord).get()
            newPref.set(json.merge(newPref.get(), oldPref.get(), activeToken))
        } else {
            newPref.set(oldPref.get())
        }
        oldPref.delete()

        return true
    }

    /**
     * Adds the accounts that are only in [old] to [new], keeping a single active account.
     *
     * [new] can come from another device, so the account that is logged in here, the one with [activeToken], stays the
     * active one and keeps that token. When logged out, [activeToken] is blank and matches no account.
     */
    private fun Json.merge(new: String, old: String, activeToken: String): String {
        val token = activeToken.takeIf { it.isNotBlank() }
        val accounts = (decodeAccounts(new) + decodeAccounts(old))
            .groupBy { it.id }
            .map { (_, sameAccount) -> sameAccount.find { it.token == token } ?: sameAccount.first() }
        val active = accounts.find { it.token == token } ?: accounts.find { it.isActive }
        return encodeToString(accounts.map { it.copy(isActive = it.id == active?.id) })
    }

    private fun Json.decodeAccounts(accounts: String): List<DiscordAccount> {
        return try {
            decodeFromString(accounts)
        } catch (_: SerializationException) {
            emptyList()
        }
    }
}
// KMK <--
