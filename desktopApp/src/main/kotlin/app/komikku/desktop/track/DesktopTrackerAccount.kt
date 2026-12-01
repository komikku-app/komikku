package app.komikku.desktop.track

import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.shikimori.ShikimoriApi
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * KMK: the name of the account a desktop tracker login logged in to, shown when the login ends (ANSWER 020), so the
 * user sees which account the app will sync to.
 *
 * The borrowed trackers store what their login read as the user name. For MyAnimeList, Bangumi, Kitsu and MDList
 * that is a name the user knows; AniList and Shikimori store the numeric user id, so their name is asked from the
 * service with the access token the login just stored (Android does not show it, so the borrowed APIs have no call for
 * it). Throws when the service cannot be reached or answers without a name; the caller says so and never takes that
 * as a confirmation.
 */
object DesktopTrackerAccount {

    private const val ANILIST_URL = "https://graphql.anilist.co/"
    private val SHIKIMORI_URL = "${ShikimoriApi.BASE_URL}/api/users/whoami"

    suspend fun name(
        tracker: Tracker,
        client: OkHttpClient = Injekt.get<NetworkHelper>().client,
        anilistUrl: String = ANILIST_URL,
        shikimoriUrl: String = SHIKIMORI_URL,
    ): String = when (tracker) {
        is Anilist -> anilistName(client, anilistUrl, tracker.getPassword())
        is Shikimori -> shikimoriName(client, shikimoriUrl, tracker.getPassword())
        else -> tracker.getUsername()
    }.takeIf { it.isNotBlank() } ?: throw IllegalStateException("${tracker.name} reported no account name")

    /** AniList's GraphQL `Viewer { name }`. */
    private suspend fun anilistName(client: OkHttpClient, url: String, token: String): String {
        val body = buildJsonObject { put("query", "query { Viewer { name } }") }.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val response = call(client, Request.Builder().url(url).post(body).header("Authorization", "Bearer $token").build())
        return Json.parseToJsonElement(response).jsonObject["data"]!!.jsonObject["Viewer"]!!.jsonObject["name"]!!.jsonPrimitive.content
    }

    /** Shikimori's `whoami`: its `nickname`. Shikimori asks every client for a User-Agent, as the borrowed interceptor sends. */
    private suspend fun shikimoriName(client: OkHttpClient, url: String, token: String): String {
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", "Komikku v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})")
            .build()
        return Json.parseToJsonElement(call(client, request)).jsonObject["nickname"]!!.jsonPrimitive.content
    }

    private suspend fun call(client: OkHttpClient, request: Request): String = withIOContext {
        client.newCall(request).awaitSuccess().use { it.body.string() }
    }
}
