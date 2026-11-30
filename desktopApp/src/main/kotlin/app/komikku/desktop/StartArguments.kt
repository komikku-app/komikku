package app.komikku.desktop

import app.komikku.desktop.track.OAuthRedirectInbox

/**
 * KMK: what a start of the desktop app does, decided from its arguments before anything else runs.
 *
 * Windows (`"Komikku.exe" "%1"`) and Linux (`Exec=… %u`) start the app with a tracker redirect as its one argument. A
 * start whose arguments contain a `komikku:` / `tachiyomisy:` address is therefore a redirect start, and nothing else:
 * no `--self-test*`, `--ui-smoke` or other flag runs in it. When the address comes together with other arguments, they
 * all come from whatever passed the link (e.g. a launcher that does not escape `"` in `"%1"`), so none of them is
 * trusted and the start is [Refused]. Addresses are taken without surrounding white space.
 */
internal sealed interface StartArguments {

    /** A start without a scheme address, with its [args] (flags such as `--self-test`, `--ui-smoke`). */
    class Normal(val args: Array<String>) : StartArguments

    /** A redirect start: only [address] (trimmed, [OAuthRedirectInbox.isRedirect]) is used, every flag is off. */
    data class Redirect(val address: String) : StartArguments

    /** A scheme address together with other arguments: nothing runs, the start exits. */
    data object Refused : StartArguments

    companion object {

        fun parse(args: Array<String>): StartArguments {
            if (args.none(::looksLikeAddress)) return Normal(args)
            if (args.size != 1) return Refused
            val address = args.single().trim()
            // A single address that is not a redirect the app takes (too long, not printable ASCII): a plain start
            return if (OAuthRedirectInbox.isRedirect(address)) Redirect(address) else Normal(emptyArray())
        }

        /** `scheme:` of one of [OAuthRedirectInbox.SCHEMES], before any check of length or characters. */
        private fun looksLikeAddress(arg: String): Boolean {
            val text = arg.trim()
            val colon = text.indexOf(':')
            return colon > 0 && text.substring(0, colon).lowercase() in OAuthRedirectInbox.SCHEMES
        }
    }
}
