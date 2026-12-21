// AM (DISCORD) -->
// Original library from https://github.com/dead8309/KizzyRPC (Thank you)
// Thank you to the 最高 man for the refactored and simplified code
// https://github.com/saikou-app/saikou
package eu.kanade.tachiyomi.data.connections.discord

/**
 * DiscordRPC is a class that implements Discord Rich Presence functionality using WebSockets.
 * @param token discord account token
 */
class DiscordRPC(
    val token: String,
    val status: String,
    // KMK -->
    /**
     * Called from a background thread when Discord refuses the connection for good,
     * with this instance and the close code.
     */
    private val onRejected: (rpc: DiscordRPC, code: Int) -> Unit,
    // KMK <--
) {
    // KMK -->
    private val discordWebSocket: DiscordWebSocket = DiscordWebSocketImpl(token, onRejected = { onRejected(this, it) })
    // KMK <--
    private var rpc: Presence? = null

    /**
     * Closes the Rich Presence connection.
     */
    fun closeRPC() {
        discordWebSocket.close()
    }

    /**
     * Sets the activity for the Rich Presence.
     * @param activity the activity to set.
     * @param since the activity start time.
     */
    suspend fun updateRPC(
        activity: Activity,
        since: Long? = null,
    ) {
        rpc = Presence(
            activities = listOf(activity),
            afk = status != "online", // Must set to true for both dnd & idle to work
            since = since,
            status = status,
        )

        rpc?.let { discordWebSocket.sendActivity(it) }
    }
}
// <-- AM (DISCORD)
