package eu.kanade.tachiyomi.data.track.yamtrack

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class YamtrackTest {

    @Test
    fun `dates survive a round trip through the server`() {
        // Local midnight in UTC+2, which is still the previous day in UTC.
        val localMidnight = 1792620000000L
        assertEquals("2026-10-21T22:00:00Z", Yamtrack.formatDate(localMidnight))
        assertEquals(localMidnight, Yamtrack.parseDate("2026-10-21T22:00:00Z"))
    }

    @Test
    fun `unset dates are cleared`() {
        assertNull(Yamtrack.formatDate(0L))
        assertEquals(0L, Yamtrack.parseDate(null))
    }

    @Test
    fun `tracking url always has a title segment`() {
        val id = Triple("mal", "manga", "1")
        val latin = Yamtrack.buildTrackingUrl("http://host/", "mal", "manga", "1", "Neru: Bugei Dōgyou")
        val japanese = Yamtrack.buildTrackingUrl("http://host", "mal", "manga", "1", "寝取")

        assertEquals("http://host/details/mal/manga/1/neru-bugei-dogyou", latin)
        assertEquals("http://host/details/mal/manga/1/1", japanese)
        assertEquals(id, Yamtrack.parseTrackingUrl(latin))
        assertEquals(id, Yamtrack.parseTrackingUrl(japanese))
    }

    @Test
    fun `covers yamtrack would reject are dropped`() {
        assertEquals("https://x.org/a.jpg", Yamtrack.usableCoverUrl("https://x.org/a.jpg"))
        assertNull(Yamtrack.usableCoverUrl("content://covers/1"))
        assertNull(Yamtrack.usableCoverUrl("https://x.org/" + "a".repeat(200)))
        assertNull(Yamtrack.usableCoverUrl(null))
    }

    @Test
    fun `api errors show the server's reason`() {
        val invalid = YamtrackApiException.from(
            400,
            """{"detail":"Invalid request: end_date.","errors":{"end_date":["End date cannot be before start date."]}}""",
        )
        assertEquals("end_date: End date cannot be before start date.", invalid.message)
        assertFalse(invalid.isApiDisabled)

        assertTrue(YamtrackApiException.from(404, """{"detail":"The API is disabled."}""").isApiDisabled)
        assertEquals("HTTP error 500", YamtrackApiException.from(500, "<html></html>").message)
    }
}
