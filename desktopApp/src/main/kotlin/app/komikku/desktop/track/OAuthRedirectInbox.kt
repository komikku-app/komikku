package app.komikku.desktop.track

import app.komikku.desktop.instance.InstanceSignal
import app.komikku.shared.track.OAuthRedirect
import exh.log.xLogE
import exh.log.xLogI
import exh.log.xLogW

/**
 * KMK: the OAuth trackers' app-scheme redirects (`komikku://myanimelist-auth?code=…`) the OS hands the desktop app: the
 * macOS open-URL event, or a start with the address as its argument (Windows / Linux), forwarded to the running app by
 * `DesktopSingleInstance`.
 *
 * A redirect is only offered to a login that waits for it ([await]: the tracker login dialog of this app, after it
 * opened the authorize page). Any other one (no login in progress, another tracker, an unknown scheme or host) is
 * ignored and logged without its parameters. The waiting login then takes it only when it carries the random `state`
 * of that login's authorize URL (`DesktopTrackerLogin.checkRedirect`), so a page or program that opens a
 * `komikku://` address while the dialog waits cannot log the app in with a code or token of its own (login CSRF). A
 * redirect the login cannot use but explains in its dialog (no `state`, no code) brings the window up like a taken
 * one, so the message is seen, but only once per login: anyone can send such an address ([Receipt]).
 */
object OAuthRedirectInbox {

    /** The schemes the trackers redirect to: `komikku` (Android's `TrackLoginActivity`), `tachiyomisy` (MDList). */
    val SCHEMES = setOf("komikku", "tachiyomisy")

    /** The longest redirect taken (what the single-instance channel carries); an AniList token makes one of about 1.1 KB. */
    const val MAX_LENGTH = InstanceSignal.MAX_ADDRESS_BYTES

    private val HOST = Regex("[a-z0-9-]{1,64}")

    /** What the waiting login did with a redirect. */
    enum class Receipt {
        /** It logs in with it. */
        LoggingIn,

        /** It cannot use it and its dialog says why: the window comes to the front so the message is seen. */
        Explained,

        /** It cannot use it and its dialog says why, but the window stays where it is (already raised, or forged). */
        Noted,

        /** Not used and nothing shown (no login waits for it, a login is running, another tracker's address). */
        Ignored,
    }

    private class Waiter(val scheme: String, val host: String, val receive: (String) -> Receipt)

    private val waiters = mutableListOf<Waiter>()

    /** Brings the window to the front after a redirect was taken (set by the window, called on the delivering thread). */
    @Volatile
    var onAccepted: (() -> Unit)? = null

    /** Whether [uri] looks like a tracker redirect: one of [SCHEMES], at most [MAX_LENGTH], printable ASCII only. */
    fun isRedirect(uri: String): Boolean {
        val text = uri.trim()
        if (text.length > MAX_LENGTH || text.any { it !in '!'..'~' }) return false
        return text.substringBefore("://", "").lowercase() in SCHEMES
    }

    /**
     * Hands the redirects to `[scheme]://[host]` to [receive] until the result is closed; [receive] says what it did
     * with the redirect ([Receipt.Ignored] e.g. while a login is already running). A newer wait for the same address
     * replaces it.
     */
    fun await(scheme: String, host: String, receive: (String) -> Receipt): AutoCloseable {
        val waiter = Waiter(scheme.lowercase(), host.lowercase(), receive)
        synchronized(waiters) {
            waiters.removeAll { it.scheme == waiter.scheme && it.host == waiter.host }
            waiters += waiter
        }
        return AutoCloseable { synchronized(waiters) { waiters.remove(waiter) } }
    }

    /**
     * Delivers [uri] to the login waiting for it; `true` when that login logs in with it ([Receipt.LoggingIn]). Any
     * thread.
     */
    fun deliver(uri: String): Boolean {
        val text = uri.trim()
        if (!isRedirect(text)) {
            xLogW("OAuth redirect: ignored an address that is not a tracker redirect")
            return false
        }
        val scheme = text.substringBefore("://").lowercase()
        val host = OAuthRedirect.parse(text).host?.lowercase()?.takeIf { HOST.matches(it) }
        if (host == null) {
            xLogW("OAuth redirect: ignored a $scheme:// address without a valid host")
            return false
        }
        val waiter = synchronized(waiters) { waiters.lastOrNull { it.scheme == scheme && it.host == host } }
        if (waiter == null) {
            xLogW("OAuth redirect: ignored $scheme://$host, no login for it is in progress")
            return false
        }
        val receipt = try {
            waiter.receive(text)
        } catch (e: Exception) {
            xLogE("OAuth redirect: the login waiting for $scheme://$host failed to take it", e)
            Receipt.Ignored
        }
        when (receipt) {
            Receipt.LoggingIn -> xLogI("OAuth redirect: $scheme://$host handed to its login")
            Receipt.Explained -> xLogW("OAuth redirect: $scheme://$host not usable, its login dialog says why")
            Receipt.Noted -> {
                xLogW("OAuth redirect: $scheme://$host not usable, noted in its login dialog")
                return false
            }
            Receipt.Ignored -> {
                xLogW("OAuth redirect: ignored $scheme://$host, its login did not take it")
                return false
            }
        }
        try {
            onAccepted?.invoke()
        } catch (e: Exception) {
            xLogE("OAuth redirect: could not bring the window to the front", e)
        }
        return receipt == Receipt.LoggingIn
    }
}
