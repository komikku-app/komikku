// KMK -->
package eu.kanade.tachiyomi.data.backup.models

import eu.kanade.domain.connections.service.ConnectionsPreferences.Companion.LEGACY_DISCORD_ACCOUNTS_KEY
import tachiyomi.core.common.preference.Preference

/**
 * Moves the saved Discord accounts, which contain login tokens, from the plain key used by older versions to the
 * private one. A list that is already under the private key wins over the old one.
 *
 * @param keepLegacy false to drop the old list instead of moving it.
 */
fun List<BackupPreference>.withPrivateDiscordAccounts(keepLegacy: Boolean = true): List<BackupPreference> {
    val (legacy, others) = partition { it.key == LEGACY_DISCORD_ACCOUNTS_KEY }
    val privateKey = Preference.privateKey(LEGACY_DISCORD_ACCOUNTS_KEY)
    if (!keepLegacy || others.any { it.key == privateKey }) return others
    return others + legacy.map { it.copy(key = privateKey) }
}
// KMK <--
