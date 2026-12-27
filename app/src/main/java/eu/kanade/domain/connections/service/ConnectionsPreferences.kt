// AM (CONNECTIONS) -->
package eu.kanade.domain.connections.service

import eu.kanade.tachiyomi.data.connections.ConnectionsService
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class ConnectionsPreferences(
    private val preferenceStore: PreferenceStore,
) {
    fun connectionsUsername(sync: ConnectionsService) = preferenceStore.getString(
        connectionsUsername(sync.id),
        "",
    )

    fun connectionsPassword(sync: ConnectionsService) = preferenceStore.getString(
        connectionsPassword(sync.id),
        "",
    )

    fun setConnectionsCredentials(sync: ConnectionsService, username: String, password: String) {
        connectionsUsername(sync).set(username)
        connectionsPassword(sync).set(password)
    }

    fun connectionsToken(sync: ConnectionsService) = preferenceStore.getString(
        Preference.privateKey(connectionsToken(sync.id)),
        "",
    )

    val enableDiscordRPC: Preference<Boolean> = preferenceStore.getBoolean("pref_enable_discord_rpc", false)

    val discordRPCStatus: Preference<Int> = preferenceStore.getInt("pref_discord_rpc_status", 1)

    val discordRPCIncognito: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_rpc_incognito", false)

    val discordRPCIncognitoCategories: Preference<Set<String>> = preferenceStore.getStringSet(
        "discord_rpc_incognito_categories",
        emptySet(),
    )

    val useChapterTitles: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_rpc_use_chapter_titles", false)

    val discordCustomMessage: Preference<String> = preferenceStore.getString("pref_discord_custom_message", "")

    val discordShowProgress: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_show_progress", true)

    val discordShowTimestamp: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_show_timestamp", true)

    val discordShowButtons: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_show_buttons", true)

    val discordShowDownloadButton: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_show_download_button", true)

    val discordShowDiscordButton: Preference<Boolean> = preferenceStore.getBoolean("pref_discord_show_discord_button", true)

    // KMK -->
    /** Holds the login token of every saved account, so it has to stay private. */
    val discordAccounts: Preference<String> = preferenceStore.getString(
        Preference.privateKey(LEGACY_DISCORD_ACCOUNTS_KEY),
        "",
    )
    // KMK <--

    companion object {
        // KMK -->
        /** Key of [discordAccounts] before it became private. Older installs, backups and sync data still have it. */
        const val LEGACY_DISCORD_ACCOUNTS_KEY = "discord_accounts"
        // KMK <--

        fun connectionsUsername(syncId: Long) = "pref_connections_username_$syncId"

        private fun connectionsPassword(syncId: Long) = "pref_connections_password_$syncId"

        private fun connectionsToken(syncId: Long) = "connection_token_$syncId"
    }
}
// <-- AM (CONNECTIONS)
