package app.komikku.desktop.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Html
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import app.komikku.desktop.ui.reader.UnsupportedPage
import eu.kanade.tachiyomi.network.await
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * INSTRUCTION 021, F2: a source using Keiyoushi's text-interceptor library builds its HTTP client and loads every page
 * that is not drawn as text; a page drawn as text fails with the reader's "drawn as text" state. Before the text
 * classes were in the compat layer, building the client failed (`NoClassDefFoundError: android/text/TextPaint`), so
 * the whole source failed (Webtoons.com on the Mac pass).
 */
class TextInterceptorShapeTest {

    /**
     * The library's interceptor, restated from its converted classes (the shape the catalogue's 23 users share): a
     * lazy fallback font, a page URL on the host [HOST] whose path is the heading and the body, both laid out with
     * `StaticLayout` on a white 1000-pixel-wide bitmap returned as PNG; any other request goes through untouched.
     */
    private class TextInterceptor(fallbackFont: () -> Typeface?) : Interceptor {
        private val fallback by lazy(fallbackFont)

        /** The library's fallback span: the fallback font for characters the paint's own font lacks. */
        private class FallbackSpan(val typeface: Typeface) : MetricAffectingSpan() {
            override fun updateDrawState(tp: TextPaint) {
                tp.setTypeface(typeface)
            }

            override fun updateMeasureState(textPaint: TextPaint) {
                textPaint.setTypeface(typeface)
            }
        }

        private fun withFallback(text: String, paint: TextPaint): CharSequence {
            val typeface = fallback ?: return text
            val fallbackPaint = TextPaint(paint).apply { setTypeface(typeface) }
            val spannable = SpannableString(text)
            var start = 0
            while (start < text.length) {
                val end = text.offsetByCodePoints(start, 1)
                val glyph = text.substring(start, end)
                if (!paint.hasGlyph(glyph) && fallbackPaint.hasGlyph(glyph)) {
                    spannable.setSpan(FallbackSpan(typeface), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                start = end
            }
            return spannable
        }

        private fun layout(text: String, size: Float, typeface: Typeface): StaticLayout {
            val paint = TextPaint().apply {
                setColor(BLACK)
                setTextSize(size)
                setTypeface(typeface)
                setAntiAlias(true)
            }
            return StaticLayout(withFallback(text, paint), paint, 900, Layout.Alignment.ALIGN_NORMAL, 1.1f, 2f, true)
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (request.url.host != HOST) return chain.proceed(request)
            val heading = request.url.pathSegments[0].takeIf { it.isNotEmpty() }
                ?.let { layout(Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString(), 36f, Typeface.DEFAULT_BOLD) }
            val body = layout(Html.fromHtml(request.url.pathSegments[1], Html.FROM_HTML_MODE_LEGACY).toString(), 30f, Typeface.DEFAULT)
            val height = (heading?.getHeight() ?: 0) + body.getHeight() + 50
            val bitmap = Bitmap.createBitmap(1000, height, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).apply {
                drawColor(WHITE)
                heading?.let {
                    save()
                    translate(50f, 25f)
                    it.draw(this)
                    restore()
                }
                save()
                translate(50f, 25f + (heading?.getHeight() ?: 0))
                body.draw(this)
                restore()
            }
            val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 0, it) }.toByteArray()
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(png.toResponseBody("image/png".toMediaType())).build()
        }

        companion object {
            const val HOST = "tachiyomi-lib-textinterceptor"
            const val BLACK = -0x1000000
            const val WHITE = -1
        }
    }

    /** Stands in for the network: answers every request with its URL as the body. */
    private val server = Interceptor { chain ->
        val request = chain.request()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(request.url.toString().toResponseBody("image/jpeg".toMediaType())).build()
    }

    /** The source's client, built the way the catalogue's sources build theirs (`network.client.newBuilder()`). */
    private fun client(fallbackFont: () -> Typeface?): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(TextInterceptor(fallbackFont)).addInterceptor(server).build()

    private fun fetch(client: OkHttpClient, url: String): Response =
        runBlocking { client.newCall(Request.Builder().url(url).build()).await() }

    @Test
    fun `the client builds and every page that is not drawn as text loads`() {
        val client = client { null }
        fetch(client, "https://cdn.example.invalid/1.jpg").use { it.body.string() shouldBe "https://cdn.example.invalid/1.jpg" }
    }

    @Test
    fun `a page drawn as text reaches the drawn-as-text state`() {
        val url = "http://${TextInterceptor.HOST}/Author's%20note/Thanks%20for%20reading!"
        // Without a fallback font (Webtoons.com's build): laying out the text is what fails
        val layout = shouldThrow<IOException> { fetch(client { null }, url) }
        UnsupportedPage.of(layout) shouldBe UnsupportedPage.TextDrawing("android.text.StaticLayout.<init>")
        // With one (xkcd downloads a font): looking up glyphs fails first
        val glyphs = shouldThrow<IOException> { fetch(client { Typeface.create(Typeface.SERIF, Typeface.NORMAL) }, url) }
        UnsupportedPage.of(glyphs) shouldBe UnsupportedPage.TextDrawing("android.graphics.Paint.hasGlyph")
        // The paint the page was going to be drawn with was built (its settings are stored)
        TextPaint(Paint()).apply { setTextSize(36f) }.getTextSize() shouldBe 36f
    }
}
