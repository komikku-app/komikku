package app.komikku.desktop.track

import app.komikku.shared.track.OAuthRedirect
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Test

/**
 * 8.3: the "paste the redirected URL / code" login fallback for the app-scheme OAuth trackers, and the per-login `state`
 * every redirect must carry back (REVIEW_REDIRECT.md 1.1). The parsing cases use a login without a `state`.
 */
class OAuthRedirectTest {

    private val anilist = TrackerLoginMethod.OAuthPaste({ "" }, "anilist-auth", "access_token", usesState = false)
    private val myAnimeList = TrackerLoginMethod.OAuthPaste({ "" }, "myanimelist-auth", "code", usesState = false)

    private fun credential(method: TrackerLoginMethod.OAuthPaste, text: String) =
        DesktopTrackerLogin.credentialFromRedirect(DesktopTrackerLogin.newLogin(method), text, pasted = true)

    private val anilistWithState = TrackerLoginMethod.OAuthPaste(
        { "https://anilist.co/api/v2/oauth/authorize?client_id=1&response_type=token" },
        "anilist-auth",
        "access_token",
    )
    private val myAnimeListWithState = TrackerLoginMethod.OAuthPaste(
        { "https://myanimelist.net/v1/oauth2/authorize?client_id=1&code_challenge=v&response_type=code" },
        "myanimelist-auth",
        "code",
    )

    private val OAuthLogin.urlState get() = authUrl.toHttpUrl().queryParameter("state")

    @Test
    fun `each login adds its own random URL-safe state to the authorize URL and keeps the other parameters`() {
        val first = DesktopTrackerLogin.newLogin(myAnimeListWithState)
        val second = DesktopTrackerLogin.newLogin(myAnimeListWithState)
        val state = first.urlState.shouldNotBeNull()
        state shouldMatch Regex("[A-Za-z0-9_-]{43}")
        second.urlState shouldNotBe state
        first.authUrl.toHttpUrl().queryParameter("code_challenge") shouldBe "v"
        first.authUrl.toHttpUrl().queryParameter("response_type") shouldBe "code"
        // A method switched to "no state" sends none and needs none back
        DesktopTrackerLogin.newLogin(myAnimeList.copy(authUrl = myAnimeListWithState.authUrl)).urlState shouldBe null
    }

    @Test
    fun `a redirect with this login's state is accepted, in the query or in AniList's fragment`() {
        val mal = DesktopTrackerLogin.newLogin(myAnimeListWithState)
        DesktopTrackerLogin.credentialFromRedirect(mal, "komikku://myanimelist-auth?code=abc&state=${mal.urlState}", pasted = false) shouldBe "abc"
        val anilist = DesktopTrackerLogin.newLogin(anilistWithState)
        val redirect = "komikku://anilist-auth#access_token=tok&token_type=Bearer&expires_in=31536000&state=${anilist.urlState}"
        DesktopTrackerLogin.credentialFromRedirect(anilist, redirect, pasted = false) shouldBe "tok"
    }

    @Test
    fun `a redirect with a wrong state or another login's is refused, received or pasted`() {
        val login = DesktopTrackerLogin.newLogin(anilistWithState)
        val other = DesktopTrackerLogin.newLogin(anilistWithState)
        listOf(
            "komikku://anilist-auth#access_token=tok&state=",
            "komikku://anilist-auth#access_token=tok&state=wrong",
            "komikku://anilist-auth#access_token=tok&state=${other.urlState}",
            "komikku://anilist-auth#access_token=tok&state=${login.urlState}x",
            "access_token=tok&state=wrong",
            // Possibly forged: refused even when it carries no token
            "komikku://anilist-auth#error=access_denied&state=wrong",
        ).forEach { redirect ->
            DesktopTrackerLogin.checkRedirect(login, redirect, pasted = false) shouldBe RedirectCheck.WrongState
            DesktopTrackerLogin.checkRedirect(login, redirect, pasted = true) shouldBe RedirectCheck.WrongState
        }
        DesktopTrackerLogin.credentialFromRedirect(login, "access_token=tok&state=${login.urlState}", pasted = true) shouldBe "tok"
    }

    @Test
    fun `a received redirect without a state is refused as such, the same address pasted is taken`() {
        val login = DesktopTrackerLogin.newLogin(anilistWithState)
        listOf(
            "komikku://anilist-auth#access_token=tok",
            // A state in the fragment does not count when the query carries the token
            "komikku://anilist-auth?access_token=tok#state=${login.urlState}",
            "access_token=tok",
        ).forEach { redirect ->
            DesktopTrackerLogin.checkRedirect(login, redirect, pasted = false) shouldBe RedirectCheck.MissingState
            DesktopTrackerLogin.credentialFromRedirect(login, redirect, pasted = false) shouldBe null
            // ANSWER 019: pasting is the user's own action, like a bare code
            DesktopTrackerLogin.credentialFromRedirect(login, redirect, pasted = true) shouldBe "tok"
        }
    }

    @Test
    fun `a redirect without a code or token is reported as such, with or without the state`() {
        val login = DesktopTrackerLogin.newLogin(myAnimeListWithState)
        listOf(
            "komikku://myanimelist-auth?error=access_denied&state=${login.urlState}",
            "komikku://myanimelist-auth?error=access_denied",
            "komikku://myanimelist-auth?code=&state=${login.urlState}",
            "komikku://myanimelist-auth",
        ).forEach { redirect ->
            DesktopTrackerLogin.checkRedirect(login, redirect, pasted = false) shouldBe RedirectCheck.NoCredential
            DesktopTrackerLogin.checkRedirect(login, redirect, pasted = true) shouldBe RedirectCheck.NoCredential
        }
        DesktopTrackerLogin.checkRedirect(login, "komikku://anilist-auth?code=x", pasted = false) shouldBe RedirectCheck.OtherTracker
    }

    @Test
    fun `a bare pasted code or token needs no state, a received redirect is never bare`() {
        val login = DesktopTrackerLogin.newLogin(myAnimeListWithState)
        DesktopTrackerLogin.credentialFromRedirect(login, "def50200a1", pasted = true) shouldBe "def50200a1"
        DesktopTrackerLogin.credentialFromRedirect(login, "def50200a1", pasted = false) shouldBe null
    }

    @Test
    fun `token from an AniList implicit-grant fragment`() {
        val pasted = "komikku://anilist-auth#access_token=eyJ0eXAi.abc%2Bdef&token_type=Bearer&expires_in=31536000"
        OAuthRedirect.parse(pasted).host shouldBe "anilist-auth"
        credential(anilist, pasted) shouldBe "eyJ0eXAi.abc+def"
    }

    @Test
    fun `code from a query redirect, with surrounding whitespace`() {
        credential(myAnimeList, "  komikku://myanimelist-auth?code=def50200a1&state=x \n") shouldBe "def50200a1"
    }

    @Test
    fun `bare code and bare parameter list`() {
        credential(myAnimeList, "def50200a1") shouldBe "def50200a1"
        credential(myAnimeList, "code=abc&state=1") shouldBe "abc"
        credential(anilist, "access_token=tok") shouldBe "tok"
    }

    @Test
    fun `wrong tracker, missing value and empty input are rejected`() {
        credential(myAnimeList, "komikku://anilist-auth#access_token=x") shouldBe null
        credential(myAnimeList, "komikku://myanimelist-auth?error=access_denied") shouldBe null
        credential(myAnimeList, "   ") shouldBe null
    }

    @Test
    fun `query wins over fragment like Android`() {
        OAuthRedirect.parse("komikku://x-auth?code=q#code=f").value("code") shouldBe "q"
    }

    @Test
    fun `malformed percent escapes never throw and are kept`() {
        OAuthRedirect.parse("komikku://myanimelist-auth?code=abc%zz%&state=%").value("code") shouldBe "abc%zz%"
        OAuthRedirect.parse("komikku://myanimelist-auth?code=abc%2").value("code") shouldBe "abc%2"
        // Truncated UTF-8 sequence: replacement character instead of an exception
        OAuthRedirect.parse("code=a%E0%A4").value("code")!!.startsWith("a\uFFFD") shouldBe true
        OAuthRedirect.parse("komikku://anilist-auth#access_token=%%%").value("access_token") shouldBe "%%%"
        credential(myAnimeList, "komikku://myanimelist-auth?code=%G1x") shouldBe "%G1x"
        // Valid escapes still decode, `+` stays `+`
        OAuthRedirect.parse("code=a%2Fb+c%C3%A9").value("code") shouldBe "a/b+cé"
    }

    @Test
    fun `bare values with base64 padding are not key-value pairs`() {
        credential(myAnimeList, "def50200a1==") shouldBe "def50200a1=="
        credential(myAnimeList, "YWJj=") shouldBe "YWJj="
        credential(anilist, "ab+c/d=") shouldBe "ab+c/d="
        credential(myAnimeList, "a+b/c=d") shouldBe "a+b/c=d"
        // Real parameter lists keep working, also with padded values
        credential(myAnimeList, "code=abc==") shouldBe "abc=="
        credential(myAnimeList, "code=abc==&state=1") shouldBe "abc=="
        credential(myAnimeList, "komikku://myanimelist-auth?code=abc=") shouldBe "abc="
    }
}
