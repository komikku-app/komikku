package app.komikku.desktop.track

import app.komikku.shared.track.OAuthRedirect
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.anilist.AnilistApi
import eu.kanade.tachiyomi.data.track.bangumi.Bangumi
import eu.kanade.tachiyomi.data.track.bangumi.BangumiApi
import eu.kanade.tachiyomi.data.track.mdlist.MdList
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeListApi
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.shikimori.ShikimoriApi
import exh.log.xLogE
import exh.log.xLogW
import exh.md.utils.MdConstants
import exh.md.utils.MdUtil
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * KMK: how each tracker logs in on desktop (Android: `SettingsTrackingScreen` + `TrackLoginActivity`).
 *
 * The OAuth trackers' registered redirect URIs are app-scheme URIs (`komikku://<tracker>-auth`, MDList
 * `tachiyomisy://mangadex-auth`; a loopback listener would need other redirect URIs registered with each service). The
 * login opens the authorize page in the system browser and waits for the redirect: the packaged app registers both
 * schemes with the OS (macOS: the bundle's `CFBundleURLTypes`; Windows / Linux: their installers), which hands the
 * address to the running app ([OAuthRedirectInbox]). Pasting the redirected URL (or just the code / token) into the
 * dialog stays as the fallback, e.g. when the app runs from Gradle without a registration. [OAuthRedirect] extracts the
 * same parameter Android's `TrackLoginActivity` reads.
 *
 * Each login ([DesktopTrackerLogin.newLogin]) adds a random `state` to the authorize URL, and a redirect, received or
 * pasted as an address, is only used when it carries that same `state` back: one that another page or program opens
 * while the dialog waits (with a code or token issued to someone else's account, login CSRF) is refused. The client
 * secrets of Shikimori and Bangumi ship with the app and AniList's implicit grant returns the token itself, so only the
 * `state` binds their redirects to this login; MyAnimeList and MDList also have their PKCE verifier.
 */
sealed interface TrackerLoginMethod {
    /** Username + password (Kitsu, MangaUpdates, and in-test trackers). */
    data object Credentials : TrackerLoginMethod

    /**
     * Browser authorization + the redirect to `[scheme]://[host]`, received ([OAuthRedirectInbox]) or pasted; the
     * credential is its [parameter]. Each [authUrl] call starts a new login (MyAnimeList and MDList store a new PKCE
     * verifier), so call it once per login, through [DesktopTrackerLogin.newLogin]. [usesState]: the login adds a
     * `state` to the authorize URL and requires it back on the redirect; `false` only for a service that turns out not
     * to echo it (its redirects are then bound to nothing but the open dialog).
     */
    data class OAuthPaste(
        val authUrl: () -> String,
        val host: String,
        val parameter: String,
        val scheme: String = "komikku",
        val usesState: Boolean = true,
    ) : TrackerLoginMethod

    /** Komga / Kavita / Suwayomi: logged in by the matching installed source (Android: `loginNoop`). */
    data object Enhanced : TrackerLoginMethod

    /** Not used by the borrowed trackers any more (MDList logs in through [OAuthPaste] since P4); kept for tracker types without a desktop login. */
    data object Unsupported : TrackerLoginMethod
}

/**
 * One OAuth login of [method]: the authorize page opened for it ([authUrl]) and the `state` it carries (`null` when
 * the method does not use one, [TrackerLoginMethod.OAuthPaste.usesState]). Compared by identity: each login is new.
 */
class OAuthLogin internal constructor(
    val method: TrackerLoginMethod.OAuthPaste,
    val authUrl: String,
    internal val state: String?,
) {
    /** Whether [received] is this login's `state`, compared in constant time; always `true` without a `state`. */
    fun stateMatches(received: String?): Boolean {
        if (state == null) return true
        if (received == null) return false
        return MessageDigest.isEqual(state.toByteArray(Charsets.UTF_8), received.toByteArray(Charsets.UTF_8))
    }
}

object DesktopTrackerLogin {

    private const val STATE_BYTES = 32
    private val random = SecureRandom()

    /**
     * The login method of [tracker]. Every OAuth tracker uses a `state` ([TrackerLoginMethod.OAuthPaste.usesState]); a
     * service that turns out not to send it back is switched off here with `usesState = false`, and nowhere else.
     */
    fun method(tracker: Tracker): TrackerLoginMethod = when (tracker) {
        // Each authorization URL stores a new PKCE verifier for the code exchange in the tracker's login
        is MyAnimeList -> TrackerLoginMethod.OAuthPaste(
            { MyAnimeListApi.authUrl(Injekt.get<TrackPreferences>(), tracker).toString() },
            "myanimelist-auth",
            "code",
        )
        is Anilist -> TrackerLoginMethod.OAuthPaste({ AnilistApi.authUrl().toString() }, "anilist-auth", "access_token")
        is Shikimori -> TrackerLoginMethod.OAuthPaste({ ShikimoriApi.authUrl().toString() }, "shikimori-auth", "code")
        is Bangumi -> TrackerLoginMethod.OAuthPaste({ BangumiApi.authUrl().toString() }, "bangumi-auth", "code")
        // Android: Settings → MangaDex → login (MangaDexLoginActivity), through the enabled MangaDex source (P4)
        is MdList -> TrackerLoginMethod.OAuthPaste(
            { MdConstants.Login.authUrl(MdUtil.newLoginCodeVerifier(Injekt.get<TrackPreferences>(), tracker)) },
            "mangadex-auth",
            "code",
            MdConstants.Login.redirectUri.substringBefore("://"),
        )
        is EnhancedTracker -> TrackerLoginMethod.Enhanced
        else -> TrackerLoginMethod.Credentials
    }

    /**
     * Starts a login of [method]: a new authorize URL (and PKCE verifier, for the trackers that have one) with a new
     * random `state` (256 bits, base64url) added as a query parameter, when the method uses one.
     */
    fun newLogin(method: TrackerLoginMethod.OAuthPaste): OAuthLogin {
        val url = method.authUrl()
        if (!method.usesState) return OAuthLogin(method, url, null)
        val state = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(STATE_BYTES).also(random::nextBytes))
        return OAuthLogin(method, url.toHttpUrl().newBuilder().setQueryParameter("state", state).build().toString(), state)
    }

    /**
     * The credential to log in with from [text] for [login], or `null`: when the redirect belongs to another tracker,
     * carries no value, or (an address or a `key=value` list) does not carry [login]'s `state` back. A redirect the OS
     * hands the app is always an address. Only a bare code / token pasted on its own ([OAuthRedirect.bareValue]) is
     * taken without a `state`, and only when [acceptBare]: pasting is the user's own action and a bare value has no
     * place for one. A refused `state` is logged without the redirect's parameters.
     */
    fun credentialFromRedirect(login: OAuthLogin, text: String, acceptBare: Boolean): String? {
        val method = login.method
        val redirect = OAuthRedirect.parse(text)
        if (redirect.host != null && !redirect.host.equals(method.host, ignoreCase = true)) return null
        if (redirect.bareValue != null) return redirect.bareValue.takeIf { acceptBare }
        if (!login.stateMatches(redirect.parameters["state"])) {
            val what = if (redirect.parameters["state"] == null) "without a state" else "with another login's state"
            xLogW("OAuth redirect: refused a ${method.scheme}://${method.host} redirect $what")
            return null
        }
        return redirect.value(method.parameter)
    }

    /**
     * Logs [tracker] in with [credential], the code / token [credentialFromRedirect] took: OAuth trackers'
     * `login(username, password)` takes it as password (Android does the same).
     */
    suspend fun loginWithCredential(tracker: Tracker, credential: String): Boolean {
        if (tracker is MdList) {
            // Android's MangaDexLoginActivity: the code goes to the enabled MangaDex (delegated) source, which stores
            // the MDList token; without one there is nothing to log in with
            val mangaDex = MdUtil.getEnabledMangaDex() ?: return false
            return mangaDex.login(credential) && tracker.isLoggedIn
        }
        tracker.login("", credential)
        return tracker.isLoggedIn
    }

    /**
     * Whether [tracker] has what it logs in through: an enhanced tracker a source it accepts ([enhancedAvailable]), MDList
     * an enabled MangaDex source (installed extension, language and source enabled, delegated sources on), which its
     * login and sync go through. Other trackers need nothing.
     */
    fun sourceAvailable(tracker: Tracker, sourceManager: SourceManager, sourcePreferences: SourcePreferences): Boolean = when (tracker) {
        is MdList -> MdUtil.getEnabledMangaDex(sourcePreferences, sourceManager) != null
        is EnhancedTracker -> enhancedAvailable(tracker, sourceManager)
        else -> true
    }

    /**
     * Logs out of [tracker]. MDList like Android's MangaDex settings (`MangaDexLoginHelper.logout` through the enabled
     * MangaDex source: revokes the session at MangaDex), and in any case also locally: the tracker's
     * `MangaDexAuthInterceptor` keeps the token in memory, and a later request or token refresh would send or write it
     * back after only the preference was cleared (no MangaDex source, MangaDex unreachable).
     */
    suspend fun logout(tracker: Tracker, sourceManager: SourceManager, sourcePreferences: SourcePreferences) {
        if (tracker !is MdList) {
            tracker.logout()
            return
        }
        try {
            MdUtil.getEnabledMangaDex(sourcePreferences, sourceManager)?.logout()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("MDList: could not revoke the MangaDex session", e)
        }
        tracker.interceptor.setAuth(null)
        tracker.logout()
    }

    /** Android: an enhanced tracker can be enabled when a source it accepts is installed. */
    fun enhancedAvailable(tracker: Tracker, sourceManager: SourceManager): Boolean {
        val accepted = (tracker as? EnhancedTracker)?.getAcceptedSources() ?: return false
        return sourceManager.getAll().any { it::class.qualifiedName in accepted }
    }
}
