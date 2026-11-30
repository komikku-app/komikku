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
        DesktopTrackerLogin.credentialFromRedirect(DesktopTrackerLogin.newLogin(method), text, acceptBare = true)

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
        DesktopTrackerLogin.credentialFromRedirect(mal, "komikku://myanimelist-auth?code=abc&state=${mal.urlState}", acceptBare = false) shouldBe "abc"
        val anilist = DesktopTrackerLogin.newLogin(anilistWithState)
        val redirect = "komikku://anilist-auth#access_token=tok&token_type=Bearer&expires_in=31536000&state=${anilist.urlState}"
        DesktopTrackerLogin.credentialFromRedirect(anilist, redirect, acceptBare = false) shouldBe "tok"
    }

    @Test
    fun `a redirect without a state, with a wrong one or with another login's is refused`() {
        val login = DesktopTrackerLogin.newLogin(anilistWithState)
        val other = DesktopTrackerLogin.newLogin(anilistWithState)
        listOf(
            "komikku://anilist-auth#access_token=tok",
            "komikku://anilist-auth#access_token=tok&state=",
            "komikku://anilist-auth#access_token=tok&state=wrong",
            "komikku://anilist-auth#access_token=tok&state=${other.urlState}",
            "komikku://anilist-auth#access_token=tok&state=${login.urlState}x",
            // A state in the fragment does not count when the query carries the token
            "komikku://anilist-auth?access_token=tok#state=${login.urlState}",
            // Pasted as a parameter list, the state is needed too
            "access_token=tok",
        ).forEach { redirect ->
            DesktopTrackerLogin.credentialFromRedirect(login, redirect, acceptBare = false) shouldBe null
            DesktopTrackerLogin.credentialFromRedirect(login, redirect, acceptBare = true) shouldBe null
        }
        DesktopTrackerLogin.credentialFromRedirect(login, "access_token=tok&state=${login.urlState}", acceptBare = true) shouldBe "tok"
    }

    @Test
    fun `a bare pasted code or token needs no state, a received redirect is never bare`() {
        val login = DesktopTrackerLogin.newLogin(myAnimeListWithState)
        DesktopTrackerLogin.credentialFromRedirect(login, "def50200a1", acceptBare = true) shouldBe "def50200a1"
        DesktopTrackerLogin.credentialFromRedirect(login, "def50200a1", acceptBare = false) shouldBe null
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
