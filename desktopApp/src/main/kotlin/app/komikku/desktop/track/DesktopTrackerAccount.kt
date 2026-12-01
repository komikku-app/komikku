package app.komikku.desktop.track

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.bangumi.Bangumi
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.shikimori.ShikimoriApi
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * KMK: the account a desktop tracker login logged in to, shown when the login ends (ANSWER 020), so the user sees
 * which account the app will sync to.
 *
 * The borrowed trackers store what their login read as the user name. For MyAnimeList, Kitsu and MDList that is a name
 * the user knows. AniList, Shikimori and MangaUpdates store the numeric user id, and Bangumi does too when the user
 * never set a user name, so their account is asked from the service with the token the login just stored (Android does
 * not show it, so the borrowed APIs have no call for it). Throws when the service cannot be reached or answers without
 * a name or number; the caller says so and never takes that as a confirmation.
 */
object DesktopTrackerAccount {

    /**
     * [name]: the display name, `null` when the service gives only the account's [number] (the dialog then says
     * "account number …" in words, ANSWER 022). [number]: the service's account id, shown next to the name so that
     * look-alike names can be told apart (REVIEW_STEP_ACCOUNT_CONFIRM.md F5). [username]: Bangumi's user name, when the
     * user set one.
     */
    data class Account(val name: String?, val number: String? = null, val username: String? = null) {
        init {
            require(!name.isNullOrBlank() || !number.isNullOrBlank()) { "An account has a name or a number" }
        }
    }

    private const val ANILIST_URL = "https://graphql.anilist.co/"
    private val SHIKIMORI_URL = "${ShikimoriApi.BASE_URL}/api/users/whoami"
    private const val BANGUMI_URL = "https://api.bgm.tv/v0/me"
    private const val MANGAUPDATES_URL = "https://api.mangaupdates.com/v1/account/profile"

    suspend fun account(
        tracker: Tracker,
        client: OkHttpClient = Injekt.get<NetworkHelper>().client,
        anilistUrl: String = ANILIST_URL,
        shikimoriUrl: String = SHIKIMORI_URL,
        bangumiUrl: String = BANGUMI_URL,
        mangaUpdatesUrl: String = MANGAUPDATES_URL,
    ): Account = when (tracker) {
        is Anilist -> anilistAccount(client, anilistUrl, tracker.getPassword())
        is Shikimori -> shikimoriAccount(client, shikimoriUrl, tracker.getPassword())
        is Bangumi -> bangumiAccount(client, bangumiUrl, tracker.getPassword())
        is MangaUpdates -> mangaUpdatesAccount(client, mangaUpdatesUrl, tracker.getPassword())
        else -> tracker.getUsername().takeIf { it.isNotBlank() }?.let { Account(it) }
            ?: throw IllegalStateException("${tracker.name} stored no account name")
    }

    /** AniList's GraphQL `Viewer { id name }`. */
    private suspend fun anilistAccount(client: OkHttpClient, url: String, token: String): Account {
        val body = buildJsonObject { put("query", "query { Viewer { id name } }") }.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val response = call(client, Request.Builder().url(url).post(body).header("Authorization", "Bearer $token").build())
        val viewer = response.obj("data").obj("Viewer")
        return account("AniList", viewer.text("name"), viewer.number("id"))
    }

    /** Shikimori's `whoami`: `nickname` and `id`. Shikimori asks every client for a User-Agent, as the borrowed interceptor sends. */
    private suspend fun shikimoriAccount(client: OkHttpClient, url: String, token: String): Account {
        val user = call(client, authorized(url, token))
        return account("Shikimori", user.text("nickname"), user.number("id"))
    }

    /**
     * Bangumi's `/v0/me`: `nickname` and `id`, and `username` when the user set one (the service gives the id there
     * otherwise, which the borrowed login stores as the user name).
     */
    private suspend fun bangumiAccount(client: OkHttpClient, url: String, token: String): Account {
        val user = call(client, authorized(url, token))
        val number = user.number("id")
        val username = user.text("username")?.takeIf { it != number }
        return account("Bangumi", user.text("nickname"), number, username)
    }

    /** MangaUpdates' account profile: `username` and `user_id`. */
    private suspend fun mangaUpdatesAccount(client: OkHttpClient, url: String, token: String): Account {
        val user = call(client, authorized(url, token))
        return account("MangaUpdates", user.text("username"), user.number("user_id"))
    }

    private fun account(service: String, name: String?, number: String?, username: String? = null): Account {
        if (name == null && number == null) throw IllegalStateException("$service answered without an account name or number")
        return Account(name, number, username)
    }

    private fun authorized(url: String, token: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer $token")
        .header("User-Agent", "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
        .build()

    private suspend fun call(client: OkHttpClient, request: Request): JsonObject = withIOContext {
        val body = client.newCall(request).awaitSuccess().use { it.body.string() }
        Json.parseToJsonElement(body) as? JsonObject ?: throw IllegalStateException("Not a JSON object")
    }

    private fun JsonObject.obj(key: String): JsonObject =
        this[key] as? JsonObject ?: throw IllegalStateException("No \"$key\" object in the answer")

    /** A non-blank JSON string; JSON `null` or a number is no name ("null", REVIEW_STEP_ACCOUNT_CONFIRM.md F5). */
    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

    /** A JSON integer, as text. */
    private fun JsonObject.number(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.toString()
}
