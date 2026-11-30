package app.komikku.desktop

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

/**
 * [StartArguments] (REVIEW_REDIRECT.md 1.2, 2.1): a start with a tracker redirect runs no flag, a redirect together
 * with other arguments runs nothing, and the address is taken trimmed.
 */
class StartArgumentsTest {

    private fun parse(vararg args: String) = StartArguments.parse(arrayOf(*args))

    @Test
    fun `a start with only a redirect is a redirect start`() {
        parse(REDIRECT) shouldBe StartArguments.Redirect(REDIRECT)
        parse("tachiyomisy://mangadex-auth?code=a&state=b") shouldBe StartArguments.Redirect("tachiyomisy://mangadex-auth?code=a&state=b")
        parse("KOMIKKU://anilist-auth#access_token=t") shouldBe StartArguments.Redirect("KOMIKKU://anilist-auth#access_token=t")
    }

    @Test
    fun `a redirect with surrounding white space is taken trimmed`() {
        parse(" \t$REDIRECT \n") shouldBe StartArguments.Redirect(REDIRECT)
    }

    @Test
    fun `a redirect together with flags or other arguments is refused, whatever their order`() {
        parse(REDIRECT, "--self-test-extensions=/some/share") shouldBe StartArguments.Refused
        parse("--self-test=report.txt", REDIRECT) shouldBe StartArguments.Refused
        parse("komikku://x", "--self-test-extensions=//host/share", "--self-test=") shouldBe StartArguments.Refused
        parse(REDIRECT, "--ui-smoke=folder") shouldBe StartArguments.Refused
        parse(REDIRECT, REDIRECT) shouldBe StartArguments.Refused
        parse(REDIRECT, "") shouldBe StartArguments.Refused
        // An address that would not pass the redirect checks still counts as one here
        parse("komikku://a?code=a b", "--self-test") shouldBe StartArguments.Refused
        parse(" tachiyomisy:x", "--ui-smoke") shouldBe StartArguments.Refused
    }

    @Test
    fun `a single address that is not a valid redirect starts the app without any flag`() {
        val tooLong = "komikku://a?code=" + "x".repeat(9000)
        parse(tooLong).shouldBeInstanceOf<StartArguments.Normal>().args.size shouldBe 0
        parse("komikku://a?code=\u00e9").shouldBeInstanceOf<StartArguments.Normal>().args.size shouldBe 0
    }

    @Test
    fun `a start without an address keeps its flags`() {
        val args = arrayOf("--self-test=report.txt", "--self-test-extensions=folder")
        StartArguments.parse(args).shouldBeInstanceOf<StartArguments.Normal>().args shouldBe args
        parse().shouldBeInstanceOf<StartArguments.Normal>().args.size shouldBe 0
        // Not addresses: another scheme, a flag whose value mentions the scheme
        parse("https://example.org", "--ui-smoke=komikku://x").shouldBeInstanceOf<StartArguments.Normal>().args.size shouldBe 2
    }

    private companion object {
        const val REDIRECT = "komikku://myanimelist-auth?code=def50200a1&state=x"
    }
}
