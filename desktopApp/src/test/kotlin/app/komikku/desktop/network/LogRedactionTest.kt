package app.komikku.desktop.network

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * REVIEW_STEP_TEXT_CLASSES.md findings 1 and 2, ANSWER 023: what the HTTP log redacts. Query and fragment parameters
 * and headers whose names look like a credential keep their name and lose their value; the names a diagnosis needs
 * (search terms, ids, an author, a platform, an API version) are kept.
 */
class LogRedactionTest {

    private val mask = LogRedaction.MASK

    @Test
    fun `the parameter names ANSWER 023 lists are secret, in any case`() {
        listOf(
            "code", "token", "access_token", "refresh_token", "id_token", "key", "apikey", "api_key", "password",
            "secret", "sig", "signature", "state",
        ).forEach { name ->
            LogRedaction.isSecretName(name) shouldBe true
            LogRedaction.isSecretName(name.uppercase()) shouldBe true
        }
        // Kavita's `apiKey` and other spellings, by the word they contain
        listOf("apiKey", "accessToken", "client_secret", "X-Auth-Token", "authToken", "user_password", "passwd", "sessionid")
            .forEach { LogRedaction.isSecretName(it) shouldBe true }
    }

    @Test
    fun `names that only look alike are kept`() {
        listOf(
            "keyword", "author", "authors", "countryCode", "lang_code", "statement", "page", "id", "q", "title",
            "monkey", "X-Manga-Hash", "X-Manga-Platform", "X-Api-Version", "Keep-Alive", "Accept",
        ).forEach { LogRedaction.isSecretName(it) shouldBe false }
    }

    @Test
    fun `secret query and fragment values are replaced, the rest of the URL is kept`() {
        LogRedaction.redactUrl("https://kavita.example/api/Plugin/authenticate?apiKey=abc-123&pluginName=Tachiyomi-Kavita") shouldBe
            "https://kavita.example/api/Plugin/authenticate?apiKey=$mask&pluginName=Tachiyomi-Kavita"
        LogRedaction.redactUrl("komikku://anilist-auth#access_token=tok&token_type=Bearer&expires_in=3600") shouldBe
            "komikku://anilist-auth#access_token=$mask&token_type=$mask&expires_in=3600"
        LogRedaction.redactUrl("/callback?CODE=c0de&state=s7&next=%2Fhome#frag") shouldBe "/callback?CODE=$mask&state=$mask&next=%2Fhome#frag"
        // An encoded name is decoded before it is matched
        LogRedaction.redactUrl("https://x.example/a?api%5Fkey=v&q=one+piece") shouldBe "https://x.example/a?api%5Fkey=$mask&q=one+piece"
        // Nothing to redact: unchanged, including a parameter without a value
        LogRedaction.redactUrl("https://x.example/search?keyword=one&author=oda&token") shouldBe
            "https://x.example/search?keyword=one&author=oda&token"
        LogRedaction.redactUrl("https://x.example/page/2") shouldBe "https://x.example/page/2"
        // A `Refresh` header's value
        LogRedaction.redactUrl("0; url=https://x.example/next?sig=abc") shouldBe "0; url=https://x.example/next?sig=$mask"
    }

    @Test
    fun `headers that carry a URL have its secret parameters redacted`() {
        LogRedaction.headerValue("Location", "/done?code=c&state=s") shouldBe "/done?code=$mask&state=$mask"
        LogRedaction.headerValue("Referer", "https://x.example/r?token=t") shouldBe "https://x.example/r?token=$mask"
        LogRedaction.headerValue("Content-Location", "/a?key=k") shouldBe "/a?key=$mask"
        LogRedaction.headerValue("X-Api-Version", "2") shouldBe "2"
    }

    @Test
    fun `secret headers are redacted by name, URL headers by their parameters`() {
        LogRedaction.headerValue("X-Algolia-API-Key", "algolia") shouldBe mask
        LogRedaction.headerValue("Authorization", "Bearer a") shouldBe mask
        LogRedaction.headerValue("Proxy-Authorization", "Basic a") shouldBe mask
        LogRedaction.headerValue("set-cookie", "a=b") shouldBe mask
        LogRedaction.headerValue("X-CSRF-Token", "t") shouldBe mask
        LogRedaction.headerValue("x-amz-security-token", "t") shouldBe mask
        LogRedaction.headerValue("X-Api-Version", "2") shouldBe "2"
        LogRedaction.headerValue("X-Manga-Platform", "3") shouldBe "3"
        LogRedaction.headerValue("Location", "/done?code=c&state=s") shouldBe "/done?code=$mask&state=$mask"
        LogRedaction.headerValue("Referer", "https://x.example/r?token=t") shouldBe "https://x.example/r?token=$mask"
        LogRedaction.headerValue("Content-Location", "/a?key=k") shouldBe "/a?key=$mask"
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 3: a self-hosted server typed as `https://user:password@host`. */
    @Test
    fun `the password in a URL's user info is replaced, and user info without one as a whole`() {
        LogRedaction.redactUrl("https://user:pa55w0rd@komga.example/api/v1/series?page=0") shouldBe
            "https://user:$mask@komga.example/api/v1/series?page=0"
        LogRedaction.redactUrl("https://ghp_token123@git.example/repo") shouldBe "https://$mask@git.example/repo"
        // An unencoded `@` in the password (REVIEW_STEP_TEXT_DRAWING.md finding 15)
        LogRedaction.redactUrl("https://u:p@ss@host/x") shouldBe "https://u:$mask@host/x"
        LogRedaction.headerValue("Location", "https://user:pw@h.example/next") shouldBe "https://user:$mask@h.example/next"
        // In a failure's text, and an `@` in the path or query is not user info
        LogRedaction.redactUrl("java.io.IOException: unexpected end of stream on https://me:secret@komga.home/...") shouldBe
            "java.io.IOException: unexpected end of stream on https://me:$mask@komga.home/..."
        LogRedaction.redactUrl("https://x.example/u/@oda?mail=a@b.example") shouldBe "https://x.example/u/@oda?mail=a@b.example"
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 9, the cheap part. */
    @Test
    fun `more credential names, hash routes, semicolon pairs and path parameters are redacted`() {
        listOf("jwt", "bearer", "ticket", "sign", "vkey", "X-JWT", "jwtToken").forEach { LogRedaction.isSecretName(it) shouldBe true }
        // A whole-name secret behind a hash route or an unencoded nested URL
        LogRedaction.redactUrl("https://x.example/app#/callback?code=XYZ&state=S") shouldBe
            "https://x.example/app#/callback?code=$mask&state=$mask"
        LogRedaction.redactUrl("https://x.example/login?next=/cb?code=abc&x=1") shouldBe
            "https://x.example/login?next=/cb?code=$mask&x=1"
        // `;`-separated pairs and a path parameter
        LogRedaction.redactUrl("https://x.example/a?page=1;token=t;q=b") shouldBe "https://x.example/a?page=1;token=$mask;q=b"
        LogRedaction.redactUrl("https://x.example/p;jsessionid=ABC123/view?id=2") shouldBe "https://x.example/p;jsessionid=$mask/view?id=2"
        LogRedaction.redactUrl("https://x.example/p;v=2/view") shouldBe "https://x.example/p;v=2/view"
    }
}
