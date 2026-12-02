package android.text

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.style.MetricAffectingSpan
import app.komikku.desktop.compat.UnsupportedOnDesktop
import app.komikku.desktop.compat.text.TestFont
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * INSTRUCTION 021, F2: the text classes Keiyoushi's text-interceptor library (and the speech-bubble and caption
 * extensions) link against exist: constructors and setters store their values, so an extension's HTTP client with the
 * interceptor can be built and its other pages work. ANSWER 023, step 1 makes what text pages need real
 * (`TextDrawingTest`); whatever only the speech-bubble overlays and captions need (step 2) still throws
 * [UnsupportedOnDesktop] naming the class and member, which the reader shows as "drawn as text".
 */
class TextLayoutTest {

    @Test
    fun `text paints store what is set on them`() {
        val paint = TextPaint().apply {
            setColor(-0x1000000)
            setTextSize(36f)
            setAntiAlias(true)
            setTextAlign(Paint.Align.CENTER)
            setTextScaleX(1.5f)
            setLetterSpacing(0.1f)
        }
        paint.setTypeface(Typeface.DEFAULT_BOLD) shouldBeSameInstanceAs Typeface.DEFAULT_BOLD
        paint.getTypeface() shouldBeSameInstanceAs Typeface.DEFAULT_BOLD
        paint.getTextSize() shouldBe 36f
        paint.getTextAlign() shouldBe Paint.Align.CENTER
        paint.getTextScaleX() shouldBe 1.5f
        paint.getLetterSpacing() shouldBe 0.1f
        paint.isAntiAlias().shouldBeTrue()

        // TextPaint(Paint) copies, as the library does for its fallback font
        val copy = TextPaint(paint)
        copy.getColor() shouldBe -0x1000000
        copy.getTextSize() shouldBe 36f
        copy.getTypeface() shouldBeSameInstanceAs Typeface.DEFAULT_BOLD
        copy.setTypeface(null) shouldBe null
        paint.getTypeface() shouldBeSameInstanceAs Typeface.DEFAULT_BOLD

        val other = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            bgColor = 1
            baselineShift = 2
            linkColor = 3
            density = 2f
        }
        TextPaint().apply { set(other) }.let {
            it.bgColor shouldBe 1
            it.baselineShift shouldBe 2
            it.linkColor shouldBe 3
            it.density shouldBe 2f
            it.isAntiAlias().shouldBeTrue()
        }
        // As Android (Skia): a negative size is ignored, 0 is kept
        TextPaint().apply { setTextSize(-1f) }.getTextSize() shouldBe 12f
        TextPaint().apply { setTextSize(0f) }.getTextSize() shouldBe 0f
        // Android's defaults
        Paint().getTextSize() shouldBe 12f
        Paint().getTextAlign() shouldBe Paint.Align.LEFT
        Paint().getTypeface() shouldBe null
    }

    @Test
    fun `typefaces keep their family and style`(@TempDir dir: File) {
        Typeface.DEFAULT.getStyle() shouldBe Typeface.NORMAL
        Typeface.DEFAULT_BOLD.isBold().shouldBeTrue()
        Typeface.DEFAULT_BOLD.isItalic().shouldBeFalse()
        Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC).let {
            it.isBold().shouldBeTrue()
            it.isItalic().shouldBeTrue()
        }
        Typeface.create("monospace", Typeface.ITALIC).getStyle() shouldBe Typeface.ITALIC
        Typeface.defaultFromStyle(Typeface.BOLD).isBold().shouldBeTrue()
        Typeface.create(null as Typeface?, Typeface.NORMAL) shouldBeSameInstanceAs Typeface.DEFAULT
        listOf(Typeface.SANS_SERIF, Typeface.MONOSPACE).forEach { it.getStyle() shouldBe Typeface.NORMAL }

        // A downloaded font file (xkcd's fallback font) is read; a missing file, or one that is not a font, fails as on
        // Android (ANSWER 023 settles REVIEW_STEP_TEXT_CLASSES.md finding 10)
        val font = TestFont.writeTo(File(dir, "font.ttf"))
        Typeface.createFromFile(font).getStyle() shouldBe Typeface.NORMAL
        Typeface.createFromFile(font.path).getStyle() shouldBe Typeface.NORMAL
        shouldThrow<RuntimeException> { Typeface.createFromFile(File(dir, "missing.ttf")) }
        val notAFont = File(dir, "not-a-font.ttf").apply { writeBytes(byteArrayOf(0, 1, 0, 0)) }
        shouldThrow<RuntimeException> { Typeface.createFromFile(notAFont) }.message shouldBe "native typeface cannot be made"
    }

    @Test
    fun `what only overlays and captions need names what is missing`() {
        val paint = TextPaint().apply { setTextSize(30f) }
        shouldThrow<UnsupportedOnDesktop> { paint.measureText("a") }.needs shouldBe "android.graphics.Paint.measureText"
        shouldThrow<UnsupportedOnDesktop> { paint.getFontMetrics() }.needs shouldBe "android.graphics.Paint.getFontMetrics"
        shouldThrow<UnsupportedOnDesktop> { paint.getFontMetrics(Paint.FontMetrics()) }
        shouldThrow<UnsupportedOnDesktop> { paint.getFontSpacing() }
        shouldThrow<UnsupportedOnDesktop> { paint.getTextBounds("a", 0, 1, Rect()) }.needs shouldBe
            "android.graphics.Paint.getTextBounds"

        val layout = StaticLayout("text", paint, 900, Layout.Alignment.ALIGN_NORMAL, 1.1f, 2f, true)
        shouldThrow<UnsupportedOnDesktop> { layout.getLineCount() }.needs shouldBe "android.text.Layout.getLineCount"
        shouldThrow<UnsupportedOnDesktop> { layout.getLineTop(0) }
        shouldThrow<UnsupportedOnDesktop> { layout.getLineBottom(0) }
        shouldThrow<UnsupportedOnDesktop> { layout.getLineWidth(0) }

        val builder = StaticLayout.Builder.obtain("text", 0, 4, paint, 900)
        builder.setAlignment(Layout.Alignment.ALIGN_CENTER) shouldBeSameInstanceAs builder
        builder.setLineSpacing(2f, 1.1f).setIncludePad(false).setMaxLines(3) shouldBeSameInstanceAs builder
        shouldThrow<UnsupportedOnDesktop> { builder.build() }.needs shouldBe "android.text.StaticLayout\$Builder.build"

        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        shouldThrow<UnsupportedOnDesktop> { Canvas(bitmap).drawText("x", 0f, 0f, paint) }
        bitmap.recycle()

        Layout.Alignment.entries.map { it.name } shouldBe listOf("ALIGN_NORMAL", "ALIGN_OPPOSITE", "ALIGN_CENTER")
    }

    @Test
    fun `an extension's font span can be created and applied to a paint`() {
        // The library's span: a MetricAffectingSpan that sets its typeface on the paint
        class TypefaceSpan(private val typeface: Typeface) : MetricAffectingSpan() {
            override fun updateDrawState(tp: TextPaint) {
                tp.setTypeface(typeface)
            }

            override fun updateMeasureState(textPaint: TextPaint) {
                textPaint.setTypeface(typeface)
            }
        }
        val span = TypefaceSpan(Typeface.SERIF)
        val paint = TextPaint()
        span.updateMeasureState(paint)
        paint.getTypeface() shouldBeSameInstanceAs Typeface.SERIF
        span.getUnderlying() shouldBeSameInstanceAs span
        SpannableString("text").setSpan(span, 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
