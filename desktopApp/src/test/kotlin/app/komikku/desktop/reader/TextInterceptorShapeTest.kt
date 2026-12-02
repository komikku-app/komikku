package app.komikku.desktop.reader

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Typeface
import android.text.Html
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import app.komikku.desktop.DesktopServices
import app.komikku.desktop.compat.text.TestFont
import app.komikku.desktop.ui.reader.UnsupportedPage
import eu.kanade.tachiyomi.network.await
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.DesktopPreferenceStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * INSTRUCTION 021, F2: a source using Keiyoushi's text-interceptor library builds its HTTP client and loads every page
 * that is not drawn as text. Before the text classes were in the compat layer, building the client failed
 * (`NoClassDefFoundError: android/text/TextPaint`), so the whole source failed (Webtoons.com on the Mac pass).
 * ANSWER 023, step 1: a page drawn as text is now drawn, a PNG of the width the library asks for with the text inked on
 * it (the headless proof; seeing it in the packaged app is the on-device step); a page whose script no installed font
 * has reaches the "drawn as text" state naming the script. One case goes through the app's own client chain
 * (`network.client.newBuilder()`, as the catalogue's sources build theirs: master's interceptors, the desktop log).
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

    @TempDir
    lateinit var dir: File

    private val services by lazy {
        DesktopServices(
            application = Application(dir.resolve("data")),
            preferenceStore = DesktopPreferenceStore(dir.resolve("preferences.json")),
        )
    }

    @AfterEach
    fun closeCache() {
        if (appClient) services.network.client.cache?.close()
    }

    private var appClient = false

    /**
     * The source's client: from the app's `network.client.newBuilder()` (as the catalogue's sources build theirs) when
     * [fromApp], else a bare builder; [server] stands in for the network either way.
     */
    private fun client(fromApp: Boolean = false, fallbackFont: () -> Typeface?): OkHttpClient {
        val builder = if (fromApp) services.network.client.newBuilder().also { appClient = true } else OkHttpClient.Builder()
        return builder.addInterceptor(TextInterceptor(fallbackFont)).addInterceptor(server).build()
    }

    /** The PNG page [response] carries, decoded: its width, height and how many of its pixels are not white. */
    private fun decoded(response: Response): Triple<Int, Int, Int> {
        response.body.contentType().toString() shouldBe "image/png"
        val bytes = response.body.bytes()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!
        val inked = (0 until bitmap.getHeight()).sumOf { y -> (0 until bitmap.getWidth()).count { x -> bitmap.getPixel(x, y) != -1 } }
        return Triple(bitmap.getWidth(), bitmap.getHeight(), inked).also { bitmap.recycle() }
    }

    private fun fetch(client: OkHttpClient, url: String): Response =
        runBlocking { client.newCall(Request.Builder().url(url).build()).await() }

    @Test
    fun `the client builds and every page that is not drawn as text loads`() {
        val client = client { null }
        fetch(client, "https://cdn.example.invalid/1.jpg").use { it.body.string() shouldBe "https://cdn.example.invalid/1.jpg" }
    }

    @Test
    fun `a page drawn as text is drawn, a PNG of the width the library asks for`() {
        val url = "http://${TextInterceptor.HOST}/Author's%20note/Thanks%20for%20reading!%20See%20you%20next%20week."
        // Webtoons.com's build (no fallback font), through the app's client chain
        val (width, height, inked) = fetch(client(fromApp = true) { null }, url).use(::decoded)
        width shouldBe 1000
        height shouldBeGreaterThan 50
        inked shouldBeGreaterThan 0
        // xkcd's build (a downloaded fallback font, looked up glyph by glyph), with CJK and right-to-left text. The
        // fallback is the tests' own font and the text is in its glyphs, so the page is drawn whatever fonts the machine
        // has: from the system's fonts where they have the characters, else from the extension's font (Linux runners
        // have no CJK font)
        val mixed = "http://${TextInterceptor.HOST}/%E4%B8%80%E4%B8%81%E4%B8%83/Notes%20%E4%B8%87%E4%B8%88%E4%B8%89%20%D7%A9%D7%9C%D7%95%D7%9D"
        val fallback = fetch(client { Typeface.createFromFile(TestFont.writeTo(File(dir, "fallback.ttf"))) }, mixed).use(::decoded)
        fallback.first shouldBe 1000
        fallback.third shouldBeGreaterThan 0
        // A longer text needs a taller page
        val longer = fetch(client { null }, url + "%20More%20text.".repeat(40)).use(::decoded)
        longer.second shouldBeGreaterThan height
    }

    @Test
    fun `a page whose script no installed font has reaches the drawn-as-text state naming it`() {
        // U+0378 is unassigned: no font has it
        val url = "http://${TextInterceptor.HOST}/Note/Text%20%CD%B8"
        val error = shouldThrow<IOException> { fetch(client(fromApp = true) { null }, url) }
        val unsupported = UnsupportedPage.of(error)
        unsupported.shouldBeInstanceOf<UnsupportedPage.TextDrawing>()
        unsupported.needs shouldBe "android.text.StaticLayout.<init>"
        unsupported.missingScript.shouldNotBeNull()
    }
}
