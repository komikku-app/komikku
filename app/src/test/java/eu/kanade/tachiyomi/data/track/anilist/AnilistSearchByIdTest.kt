package eu.kanade.tachiyomi.data.track.anilist

import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.dto.ALIdSearchResult
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.registry.default.DefaultRegistrar

class AnilistSearchByIdTest {

    /** Same configuration as the app's, see [eu.kanade.tachiyomi.di.AppModule]. */
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private lateinit var previousInjekt: InjektScope

    @BeforeEach
    fun setUp() {
        previousInjekt = Injekt
        Injekt = InjektScope(DefaultRegistrar()).apply { addSingleton(json) }
    }

    @AfterEach
    fun tearDown() {
        Injekt = previousInjekt
    }

    @Test
    fun `reply with staff is parsed`() {
        val media = json.decodeFromString<ALIdSearchResult>(reply(withStaff = true)).data.media

        media.id shouldBe 30002L
        media.title.userPreferred shouldBe "Berserk"
        media.staff.edges.map { it.role to it.node.name() } shouldBe listOf(
            "Story & Art" to "Kentarou Miura",
            "Assistant" to "Kouji Mori",
        )
    }

    @Test
    fun `reply without staff is rejected`() {
        val error = shouldThrow<SerializationException> {
            json.decodeFromString<ALIdSearchResult>(reply(withStaff = false))
        }

        error.message shouldContain "'staff'"
    }

    @Test
    fun `searchById asks for the staff its reply is parsed with`() {
        // Answers in place of the real interceptor, which needs a login, so that nothing reaches the network.
        val interceptor = mockk<AnilistInterceptor> {
            every { intercept(any()) } answers { anilistServer(firstArg()) }
        }
        val api = AnilistApi(OkHttpClient(), interceptor)

        val track = runBlocking { api.searchById("30002") }

        track.remote_id shouldBe 30002L
        track.title shouldBe "Berserk"
        track.authors shouldBe listOf("Kentarou Miura")
        track.artists shouldBe listOf("Kentarou Miura")
    }

    @Test
    fun `searchById keeps an entry private when it is private on the user's list`() {
        searchByIdOnTracker(listEntryPrivate = true).private shouldBe true
    }

    @Test
    fun `searchById keeps an entry public when it is public on the user's list`() {
        searchByIdOnTracker(listEntryPrivate = false).private shouldBe false
    }

    @Test
    fun `searchById finds an entry that is not on the user's list`() {
        val track = searchByIdOnTracker(listEntryPrivate = null)

        track.remote_id shouldBe 30002L
        track.private shouldBe false
    }

    /**
     * Runs [Anilist.searchById] logged in, against [anilistServer].
     *
     * @param listEntryPrivate whether the user's list entry is private, or null when the manga isn't on the list
     */
    private fun searchByIdOnTracker(listEntryPrivate: Boolean?): TrackSearch {
        val trackPreferences = mockk<TrackPreferences> {
            every { trackUsername(any()) } returns InMemoryPreference("username", "1", "")
            every { trackPassword(any()) } returns InMemoryPreference("password", "access-token", "")
            every { anilistScoreType } returns InMemoryPreference("score_type", null, Anilist.POINT_10)
        }
        val networkHelper = mockk<NetworkHelper> {
            every { client } returns OkHttpClient.Builder()
                .addInterceptor { anilistServer(it, listEntryPrivate) }
                .build()
        }
        Injekt.addSingleton(trackPreferences)
        Injekt.addSingleton(networkHelper)

        return runBlocking { Anilist(TrackerManager.ANILIST).searchById("30002")!! }
    }

    /**
     * Answers like AniList's GraphQL API: the staff is only in the reply when the query asks for it, and a query for
     * the user's list gets the entry described by [listEntryPrivate].
     */
    private fun anilistServer(chain: Interceptor.Chain, listEntryPrivate: Boolean? = null): Response {
        val request = chain.request()
        val payload = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        val query = json.parseToJsonElement(payload).jsonObject.getValue("query").jsonPrimitive.content
        val body = if ("mediaList(" in query) listReply(listEntryPrivate) else reply(withStaff = "staff" in query)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun listReply(private: Boolean?): String {
        val entry = """
            {
                "id": 1,
                "status": "CURRENT",
                "scoreRaw": 0,
                "progress": 3,
                "private": $private,
                "startedAt": { "year": null, "month": null, "day": null },
                "completedAt": { "year": null, "month": null, "day": null },
                "media": ${media(withStaff = true)}
            }
        """.trimIndent()
        return """{ "data": { "Page": { "mediaList": [${if (private != null) entry else ""}] } } }"""
    }

    private fun reply(withStaff: Boolean) = """{ "data": { "Media": ${media(withStaff)} } }"""

    private fun media(withStaff: Boolean): String {
        val staff = """
            ,"staff": {
                "edges": [
                    {
                        "role": "Story & Art",
                        "id": 1,
                        "node": {
                            "name": {
                                "full": "Kentarou Miura",
                                "userPreferred": "Kentarou Miura",
                                "native": "三浦建太郎"
                            }
                        }
                    },
                    {
                        "role": "Assistant",
                        "id": 2,
                        "node": {
                            "name": {
                                "full": "Kouji Mori",
                                "userPreferred": "Kouji Mori",
                                "native": null
                            }
                        }
                    }
                ]
            }
        """.trimIndent()
        return """
            {
                "id": 30002,
                "title": { "userPreferred": "Berserk" },
                "coverImage": { "large": "https://example.org/cover.jpg" },
                "format": "MANGA",
                "status": "RELEASING",
                "chapters": null,
                "description": null,
                "startDate": { "year": 1989, "month": 8, "day": 25 },
                "averageScore": 93
                ${if (withStaff) staff else ""}
            }
        """.trimIndent()
    }
}
