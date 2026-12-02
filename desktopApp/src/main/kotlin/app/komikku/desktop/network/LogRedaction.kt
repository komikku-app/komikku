package app.komikku.desktop.network

import java.net.URLDecoder

/**
 * What the HTTP log ([DesktopHttpLog]) hides before it writes to the log file, which users attach to bug reports
 * (REVIEW_STEP_TEXT_CLASSES.md findings 1 and 2, ANSWER 023): the values of query and fragment parameters whose names
 * look like a credential and the password of a URL's user info (REVIEW_STEP_TEXT_DRAWING.md finding 3), in every logged
 * URL and in the headers that carry a URL, and the values of secret headers.
 * A redacted value becomes [MASK]; the name stays, so the log still shows that the parameter or header was sent.
 *
 * The name rule ([isSecretName]), case-insensitive:
 * - the names ANSWER 023 lists, as whole names: `code`, `state` and `sig` only as whole names, because as parts of a
 *   name (`countryCode`, `statement`) they are rarely secrets and a diagnosis needs them;
 * - a name with a word (split at `_`, `-`, `.`, other punctuation and lower-to-upper case changes) such as `key`,
 *   `auth` or `session`: `apiKey`, `X-Auth-Token`, `X-Algolia-API-Key`, but not `keyword`, `author` or `Keep-Alive`;
 * - a name containing a fragment that is a credential wherever it appears (`token`, `secret`, `password`, `apikey`,
 *   `cookie`, …), for run-together names such as `accesstoken`.
 * It errs towards hiding: a hidden value costs a diagnosis little, a logged key costs the user their account.
 */
internal object LogRedaction {

    const val MASK = "██"

    /** Whole names that are secrets (ANSWER 023's list and close relatives). */
    private val SECRET_NAMES = setOf(
        "code", "token", "access_token", "refresh_token", "id_token", "key", "apikey", "api_key", "password", "secret",
        "sig", "signature", "state", "sid", "pass", "pwd", "otp", "jwt", "bearer", "ticket", "sign", "vkey",
    )

    /** Words of a name that make it a secret. */
    private val SECRET_WORDS = setOf(
        "key", "auth", "token", "secret", "password", "passwd", "pwd", "signature", "session", "sessionid", "credential",
        "credentials", "cookie", "csrf", "xsrf", "verifier", "otp", "authorization", "apikey", "jwt", "bearer", "ticket",
    )

    /** Fragments that make a name a secret wherever they appear in it. */
    private val SECRET_FRAGMENTS = listOf(
        "token", "secret", "password", "passwd", "apikey", "api_key", "accesskey", "privatekey", "authoriz",
        "credential", "cookie", "csrf", "xsrf", "sessid", "sessionid",
    )

    /** Headers whose value is (or contains) a URL, whose parameters are redacted ([redactUrl]). */
    private val URL_HEADERS = setOf("location", "content-location", "refresh", "referer")

    private val WORD_BOUNDARY = Regex("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])")

    fun isSecretName(name: String): Boolean {
        val lower = name.lowercase()
        if (lower in SECRET_NAMES) return true
        if (SECRET_FRAGMENTS.any { it in lower }) return true
        return name.split(WORD_BOUNDARY).any { it.lowercase() in SECRET_WORDS }
    }

    /**
     * [url] (absolute, relative, or a text holding one such as a `Refresh` header's value or an exception's message)
     * with the password of its user info (`https://user:password@host`; the whole user info when it has no password,
     * often a token) and the values of its secret parameters replaced by [MASK]. Parameters are `&`- or `;`-separated
     * `name=value` pairs in the query, the fragment (a hash route's `#/callback?code=…` too) and a value that is itself
     * a URL (`?next=/cb?code=…`), and path parameters (`;jsessionid=…`); a fragment without `=` (an anchor) is kept as
     * it is.
     */
    fun redactUrl(url: String): String = redactQuery(
        USER_INFO.replace(url) { match ->
            val userInfo = match.groupValues[1]
            val user = userInfo.substringBefore(':', missingDelimiterValue = "")
            if (':' in userInfo) "//$user:$MASK@" else "//$MASK@"
        },
    )

    private fun redactQuery(url: String): String {
        val query = url.indexOf('?')
        val fragment = url.indexOf('#')
        if (query < 0 && fragment < 0) return redactPath(url)
        val queryStart = query.takeIf { it >= 0 && (fragment < 0 || it < fragment) }
        val head = queryStart ?: fragment
        return buildString {
            append(redactPath(url.substring(0, head)))
            if (queryStart != null) {
                append('?').append(redactParameters(url.substring(queryStart + 1, if (fragment >= 0) fragment else url.length)))
            }
            if (fragment >= 0) append('#').append(redactParameters(url.substring(fragment + 1)))
        }
    }

    /**
     * The value to log for the header [name]: [MASK] when its name is secret by the same rule as parameters
     * ([isSecretName]: `Authorization`, `Cookie`, `Set-Cookie`, `X-Algolia-API-Key`, `X-Auth-Token`, `X-CSRF-Token`,
     * `x-amz-security-token`, …), [value] with [redactUrl] for a header that carries a URL, else [value].
     */
    fun headerValue(name: String, value: String): String = when {
        isSecretName(name) -> MASK
        name.lowercase() in URL_HEADERS -> redactUrl(value)
        else -> value
    }

    /**
     * A URL's user info: from `//` to the last `@` before the host, with no `/`, `?`, `#` or space between (an `@` in a
     * path is not one). A password may hold an unencoded `@` (`u:p@ss@host`), so it is masked whole.
     */
    private val USER_INFO = Regex("""//([^/?#\s]*)@""")

    /** A path parameter, `;name=value`. */
    private val PATH_PARAMETER = Regex(""";([^;/?#=\s]+)=([^;/?#\s]*)""")

    private val PAIR_SEPARATOR = Regex("[&;]")

    private fun redactPath(path: String): String = PATH_PARAMETER.replace(path) { match ->
        if (isSecretName(decode(match.groupValues[1]))) ";${match.groupValues[1]}=$MASK" else match.value
    }

    private fun redactParameters(parameters: String): String {
        val separators = PAIR_SEPARATOR.findAll(parameters).map { it.value }.toList()
        return parameters.split(PAIR_SEPARATOR).mapIndexed { index, part ->
            val equals = part.indexOf('=')
            val redacted = when {
                equals < 0 -> part
                // A hash route's or a nested URL's last name: `/callback?code` is `code`
                isSecretName(decode(part.substring(0, equals)).substringAfterLast('?').substringAfterLast('/')) ->
                    part.substring(0, equals + 1) + MASK
                '?' in part.substring(equals + 1) -> part.substring(0, equals + 1) + redactQuery(part.substring(equals + 1))
                else -> part
            }
            redacted + separators.getOrElse(index) { "" }
        }.joinToString("")
    }

    private fun decode(name: String): String = try {
        URLDecoder.decode(name, Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        name
    }
}
