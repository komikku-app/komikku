package eu.kanade.tachiyomi.data.track.mangabaka

import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaLibraryEntry
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaOAuth
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Test

// KMK -->
class MangaBakaApiTest {

    private val tracker = mockk<MangaBaka>(relaxed = true)
    private val api = MangaBakaApi(1L, OkHttpClient(), mockk(relaxed = true))

    @Test
    fun `all writes include progress privacy and rating`() {
        val track = Track.create(1L).apply {
            last_chapter_read = 4.0
            private = true
            score = 80.0
        }

        val body = Json.parseToJsonElement(api.trackBody(track)).jsonObject

        body["progress_chapter"]?.jsonPrimitive?.content shouldBe "4.0"
        body["is_private"]?.jsonPrimitive?.content shouldBe "true"
        body["rating"]?.jsonPrimitive?.content shouldBe "80"
    }

    @Test
    fun `chapter progress preserves newer remote state dates privacy and rating`() {
        val track = Track.create(1L).apply {
            status = MangaBaka.READING
            last_chapter_read = 3.0
            total_chapters = 10
            score = 20.0
        }
        val remote = MangaBakaLibraryEntry(
            state = "paused",
            progressChapter = 5.0,
            rating = 80,
            isPrivate = true,
            startDate = "2024-01-02",
            finishDate = "2024-03-04",
        )

        val body = Json.parseToJsonElement(api.trackBody(track, didReadChapter = true, remoteEntry = remote)).jsonObject

        body["state"]?.jsonPrimitive?.content shouldBe "paused"
        body["progress_chapter"]?.jsonPrimitive?.content shouldBe "5.0"
        body["is_private"]?.jsonPrimitive?.content shouldBe "true"
        body["rating"]?.jsonPrimitive?.content shouldBe "80"
        body["start_date"]?.jsonPrimitive?.content shouldBe "2024-01-02"
        body["finish_date"]?.jsonPrimitive?.content shouldBe "2024-03-04"
    }

    @Test
    fun `chapter progress does not downgrade a completed entry`() {
        val track = Track.create(1L).apply {
            status = MangaBaka.READING
            last_chapter_read = 5.0
            total_chapters = 10
        }
        val remote = MangaBakaLibraryEntry(
            state = "completed",
            progressChapter = 10.0,
            finishDate = "2024-03-04",
        )

        val body = Json.parseToJsonElement(api.trackBody(track, didReadChapter = true, remoteEntry = remote)).jsonObject

        body["state"]?.jsonPrimitive?.content shouldBe "completed"
        body["progress_chapter"]?.jsonPrimitive?.content shouldBe "10.0"
        body["finish_date"]?.jsonPrimitive?.content shouldBe "2024-03-04"
    }

    @Test
    fun `chapter progress does not change an already completed local track`() {
        val track = Track.create(1L).apply {
            status = MangaBaka.COMPLETED
            last_chapter_read = 10.0
            total_chapters = 10
            finished_reading_date = 1_700_000_000_000
        }

        track.applyChapterProgressUpdate()

        track.status shouldBe MangaBaka.COMPLETED
        track.finished_reading_date shouldBe 1_700_000_000_000
    }

    @Test
    fun `a login exchange cannot restore authentication after logout`() {
        every { tracker.restoreToken() } returns null
        val interceptor = MangaBakaInterceptor(tracker)
        val loginAttempt = interceptor.beginLogin()
        val token = MangaBakaOAuth("access", "refresh")

        interceptor.logout()

        interceptor.setAuthForLogin(token, loginAttempt, "user") shouldBe false
        verify(exactly = 0) { tracker.saveSession(any(), any()) }
    }
}
// KMK <--
