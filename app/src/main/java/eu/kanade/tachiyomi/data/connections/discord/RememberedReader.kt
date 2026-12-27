// KMK -->
package eu.kanade.tachiyomi.data.connections.discord

/**
 * What the app's reader shows, kept so Rich Presence can show it again after a start or restart: the reader's own
 * update is dropped while the service isn't running.
 *
 * The reader's updates are numbered here, under the same lock as [forRestart], so a start or restart either sees
 * an update or comes before it, and then the update's higher number replaces what the restart shows.
 */
internal class RememberedReader(private val order: PresenceUpdateOrder) {
    private var readerData: ReaderData? = null

    /** Numbers an update of the reader and remembers [readerData], which is null when the reader is left. */
    @Synchronized
    fun next(readerData: ReaderData?): Long {
        this.readerData = readerData
        return order.next()
    }

    /**
     * The remembered chapter, or null for the last screen, with a new number. The new connection shows nothing yet,
     * so the restart must not lose to an update shown before it, such as a tab next to the reader in split screen.
     * Leaving the reader or a newer reader update is numbered after it and still wins.
     */
    @Synchronized
    fun forRestart(): Pair<ReaderData?, Long> = readerData to order.next()
}
// KMK <--
