package android.text

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Typeface
import app.komikku.desktop.compat.DesktopLog
import app.komikku.desktop.compat.NoFontForScript
import app.komikku.desktop.compat.text.DesktopFonts
import app.komikku.desktop.compat.text.TestFont
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.paragraph.RectHeightMode
import org.jetbrains.skia.paragraph.RectWidthMode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * ANSWER 023, step 1: `StaticLayout` lays text out with Skia's paragraph API and `Layout.draw` paints it. Legible, not
 * pixel-equal: known answers on layout properties with the tests' own monospaced font ([TestFont]: at size 20 each
 * character is 10 pixels wide and each line 20 high), not on pixels. The text fits the width it asked for and is
 * never cut off, right-to-left and CJK text come out in their order, missing glyphs name their script, and several
 * interceptor threads lay out and draw at once.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TextDrawingTest {

    @TempDir
    lateinit var dir: File

    /** In the current test's folder (JUnit gives each test its own), written once per folder. */
    private val fontFile: File get() = File(dir, "boxes.ttf").also { if (!it.exists()) TestFont.writeTo(it) }

    /** Loaded for every paint, as an extension's source instances do (and so loaded again after the cap dropped it). */
    private val font: Typeface get() = Typeface.createFromFile(fontFile)

    private fun paint(size: Float = 20f) = TextPaint().apply {
        setTypeface(font)
        setTextSize(size)
        setColor(BLACK)
        setAntiAlias(true)
    }

    private fun layout(
        text: String,
        width: Int = 100,
        multiplier: Float = 1f,
        add: Float = 0f,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
    ) = StaticLayout(text, paint(), width, align, multiplier, add, false)

    private val StaticLayout.lines: Int get() = laidOut!!.lineCount

    @Test
    fun `the height grows with the text, one line height per line`() {
        layout("aaaa").let {
            it.lines shouldBe 1
            it.getHeight() shouldBe 20
        }
        // "aaaa bbbb" fills 90 of 100 pixels; the next word wraps
        layout("aaaa bbbb cccc").let {
            it.lines shouldBe 2
            it.getHeight() shouldBe 40
        }
        layout("aaaa bbbb cccc dddd eeee").lines shouldBe 3
        layout("aaaa bbbb cccc dddd eeee").getHeight() shouldBe 60
        // A hard line break
        layout("a\nb\nc").lines shouldBe 3
        // Android's spacing: (descent - ascent) * multiplier + add per line
        layout("aaaa bbbb cccc", multiplier = 1.5f, add = 2f).getHeight() shouldBe 2 * (20 * 15 / 10 + 2)
    }

    @Test
    fun `the text fits the width and a word longer than the width is broken, not cut off`() {
        val long = "a".repeat(25)
        val layout = layout(long)
        layout.lines shouldBe 3
        layout.laidOut!!.paragraph.longestLine shouldBeLessThanOrEqual 100f
        // Every character has a box on the paragraph, so none was dropped
        layout.laidOut!!.paragraph.getRectsForRange(0, 25, RectHeightMode.TIGHT, RectWidthMode.TIGHT)
            .sumOf { (it.rect.right - it.rect.left).toDouble() } shouldBe 250.0
        layout("aaaa bbbb cccc dddd", width = 40).laidOut!!.paragraph.longestLine shouldBeLessThanOrEqual 40f
    }

    @Test
    fun `CJK breaks between ideographs and right-to-left text runs from the right`() {
        val cjk = (0x4E00..0x4E0F).joinToString("") { String(Character.toChars(it)) } + "一丁七"
        layout(cjk).lines shouldBe 2

        // Hebrew alone: a right-to-left paragraph, its first letter at the right edge, the next one left of it
        val hebrew = layout("אבג", width = 100)
        val paragraph = hebrew.laidOut!!.paragraph
        val first = paragraph.getRectsForRange(0, 1, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect
        val second = paragraph.getRectsForRange(1, 2, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect
        first.right shouldBe 100f
        (second.right <= first.left).shouldBeTrue()
        // Mixed, left-to-right paragraph: the Hebrew word keeps its own order inside it
        val mixed = layout("ab אבג", width = 100).laidOut!!.paragraph
        val aleph = mixed.getRectsForRange(3, 4, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect
        val gimel = mixed.getRectsForRange(5, 6, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect
        (aleph.left > gimel.left).shouldBeTrue()
    }

    @Test
    fun `alignment and include-pad follow Android`() {
        val centred = layout("aa", align = Layout.Alignment.ALIGN_CENTER).laidOut!!.paragraph
        centred.getRectsForRange(0, 1, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect.left shouldBe 40f
        val opposite = layout("aa", align = Layout.Alignment.ALIGN_OPPOSITE).laidOut!!.paragraph
        opposite.getRectsForRange(1, 2, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect.right shouldBe 100f
        // The test font's top and bottom are its ascent and descent: no padding
        StaticLayout("aa", paint(), 100, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, true).getHeight() shouldBe 20
        shouldThrow<IllegalArgumentException> { layout("a", width = -1) }
    }

    @Test
    fun `draw paints the text inside its layout's box`() {
        val bitmap = Bitmap.createBitmap(120, 60, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(WHITE)
            translate(10f, 5f)
            layout("aaaa bbbb cccc").draw(this)
        }
        val inked = (0 until 60).flatMap { y -> (0 until 120).filter { x -> bitmap.getPixel(x, y) != WHITE }.map { x -> x to y } }
        inked.size shouldBeGreaterThan 0
        // Two lines from (10, 5): 90 and 40 pixels wide, 20 high each; boxes are 0.4 em wide in a 0.5 em cell (pixels
        // 1 to 89 of the line). Anti-aliasing and the platform's glyph smoothing may widen an edge by 2 pixels.
        inked.minOf { it.first } shouldBeInRange (10 + 1 - 2)..(10 + 1)
        inked.maxOf { it.first } shouldBeInRange (10 + 88)..(10 + 88 + 2)
        inked.maxOf { it.second } shouldBeInRange (5 + 20)..(5 + 40 + 2)
        inked.minOf { it.second } shouldBeInRange (5 - 2)..(5 + 10)
        bitmap.recycle()
    }

    @Test
    fun `glyphs no installed font has name their script instead of drawing boxes`() {
        // U+0378 is unassigned: no font has it
        val error = shouldThrow<NoFontForScript> { layout("abc ͸") }
        error.codePoint shouldBe 0x378
        error.needs shouldBe "android.text.StaticLayout.<init>"
        DesktopFonts.scriptName(0xAC00, Locale.ENGLISH) shouldBe "Hangul"
        DesktopFonts.scriptName(0x3042, Locale.ENGLISH) shouldBe "Hiragana"
        DesktopFonts.scriptName(0x0627, Locale.ENGLISH) shouldBe "Arabic"
        DesktopFonts.scriptName(0x1F600, Locale.ENGLISH) shouldBe "Emoji"
        DesktopFonts.scriptName(0x0378, Locale.ENGLISH) shouldBe "Unknown"
        // Finding 21: no script name to install a font for
        listOf(0xE000, 0x0378, 0x0300).forEach { DesktopFonts.hasScriptName(it).shouldBeFalse() }
        listOf(0xAC00, 0x0627, 0x1F600, 0x0041).forEach { DesktopFonts.hasScriptName(it).shouldBeTrue() }
    }

    @Test
    fun `a font file is read once per path, replaced when it changes, and never kept open`() {
        val file = TestFont.writeTo(File(dir, "replaced.ttf"))
        val first = Typeface.createFromFile(file)
        val count = DesktopFonts.fileFontCount
        Typeface.createFromFile(file).families.first() shouldBe first.families.first()
        Typeface.createFromFile(File(dir, "./replaced.ttf").path).families.first() shouldBe first.families.first()
        DesktopFonts.fileFontCount shouldBe count
        // Read into memory: the file can be replaced and deleted while its font is in use (Windows does not delete a
        // mapped file), and the changed file replaces the typeface under the same alias
        file.writeBytes(TestFont.bytes() + ByteArray(4))
        Typeface.createFromFile(file).families.first() shouldBe first.families.first()
        DesktopFonts.fileFontCount shouldBe count
        StaticLayout(
            "aaaa",
            TextPaint().apply {
                setTypeface(first)
                setTextSize(20f)
            },
            100,
            Layout.Alignment.ALIGN_NORMAL,
            1f,
            0f,
            false,
        )
            .getHeight() shouldBe 20
        file.delete().shouldBeTrue()
        // A file that is not a font throws, as on Android
        val notAFont = File(dir, "notes.ttf").apply { writeText("not a font") }
        shouldThrow<RuntimeException> { Typeface.createFromFile(notAFont) }.message shouldBe
            "native typeface cannot be made"
        notAFont.delete().shouldBeTrue()
    }

    @Test
    fun `at most a bounded number of font files are kept, the least recently used dropped first`() {
        val fonts = (0..DesktopFonts.MAX_FILE_FONTS).map { TestFont.writeTo(File(dir, "font-$it.ttf")) }
        fonts.forEach { Typeface.createFromFile(it) }
        DesktopFonts.fileFontCount shouldBe DesktopFonts.MAX_FILE_FONTS
        // The last one loaded is kept and lays out; the first one, dropped, keeps its alias when it is loaded again
        val last = Typeface.createFromFile(fonts.last())
        StaticLayout(
            "aaaa",
            TextPaint().apply {
                setTypeface(last)
                setTextSize(20f)
            },
            100,
            Layout.Alignment.ALIGN_NORMAL,
            1f,
            0f,
            false,
        )
            .getHeight() shouldBe 20
        val dropped = Typeface.createFromFile(fonts.first())
        Typeface.createFromFile(fonts.first()).families.first() shouldBe dropped.families.first()
        DesktopFonts.fileFontCount shouldBe DesktopFonts.MAX_FILE_FONTS
        fonts.forEach { it.delete().shouldBeTrue() }
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 11: the library loads its font once per source (`by lazy`) and keeps it. */
    @Test
    fun `a typeface an extension holds keeps its font after the cap dropped the file`() {
        val held = Typeface.createFromFile(TestFont.writeTo(File(dir, "held.ttf")))
        val codePoint = TestFont.PRIVATE_USE.first { !DesktopFonts.installedFontHas(it, FontStyle.NORMAL) }
        val paint = TextPaint().apply {
            setTypeface(held)
            setTextSize(20f)
        }
        paint.hasGlyph(String(Character.toChars(codePoint))).shouldBeTrue()
        // As many other files as the cap keeps: the held one is dropped
        val others = (1..DesktopFonts.MAX_FILE_FONTS).map { TestFont.writeTo(File(dir, "other-$it.ttf")) }
        others.forEach { Typeface.createFromFile(it) }
        // Used again, it loads its file again: its glyphs and its line height (the test font's 20 px) are back
        paint.hasGlyph(String(Character.toChars(codePoint))).shouldBeTrue()
        StaticLayout("aaaa", paint, 100, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false).getHeight() shouldBe 20
        DesktopFonts.fileFontCount shouldBe DesktopFonts.MAX_FILE_FONTS
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 17: the cap drops the least recently used font, not the oldest one. */
    @Test
    fun `a font in use is not the one the cap drops while 16 or fewer are in use`() {
        fun write(name: String) = TestFont.writeTo(File(dir, "$name.ttf"))
        // The cap's worth of new files: every older font is gone, the oldest is `used`
        val used = write("used")
        val usedTypeface = Typeface.createFromFile(used)
        val usedAlias = DesktopFonts.register(used)!!
        val idle = (1 until DesktopFonts.MAX_FILE_FONTS).map { DesktopFonts.register(write("idle-$it"))!! }
        DesktopFonts.isLoaded(usedAlias).shouldBeTrue()
        // 17th font and more: the one used between registrations stays, the idle ones go in the order they were added
        (0 until 12).forEach {
            usedTypeface.families
            DesktopFonts.register(write("late-$it"))!!
            // Checked right after the registration, before a use could load it again
            DesktopFonts.isLoaded(usedAlias).shouldBeTrue()
        }
        idle.take(12).forEach { DesktopFonts.isLoaded(it).shouldBeFalse() }
        DesktopFonts.fileFontCount shouldBe DesktopFonts.MAX_FILE_FONTS
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 19: a dropped font whose file is gone is not opened for every character. */
    @Test
    fun `a dropped font whose file is gone fails once, and loads again when the file comes back`() {
        val file = TestFont.writeTo(File(dir, "vanishing.ttf"))
        val held = Typeface.createFromFile(file)
        val alias = held.families.first()
        val codePoint = TestFont.PRIVATE_USE.first { !DesktopFonts.installedFontHas(it, FontStyle.NORMAL) }
        val text = String(Character.toChars(codePoint))
        val paint = TextPaint().apply {
            setTypeface(held)
            setTextSize(20f)
        }
        // Dropped by the cap, then the file is deleted
        (1..DesktopFonts.MAX_FILE_FONTS).forEach { TestFont.writeTo(File(dir, "flush-$it.ttf")).let(DesktopFonts::register) }
        DesktopFonts.isLoaded(alias).shouldBeFalse()
        file.delete().shouldBeTrue()

        val warnings = Collections.synchronizedList(mutableListOf<String>())
        val sink = DesktopLog.sink
        DesktopLog.sink = { priority, _, message -> if (priority >= DesktopLog.WARN) warnings += message }
        try {
            val before = DesktopFonts.loadFailures
            (1..50).forEach { paint.hasGlyph(text).shouldBeFalse() }
            (DesktopFonts.loadFailures - before) shouldBe 1
            warnings.size shouldBe 1
        } finally {
            DesktopLog.sink = sink
        }

        // The file reappears: it is tried again, under its alias
        TestFont.writeTo(file)
        paint.hasGlyph(text).shouldBeTrue()
        DesktopFonts.isLoaded(alias).shouldBeTrue()
    }

    /**
     * REVIEW_STEP_TEXT_DRAWING.md finding 22: a dropped font whose file is there but cannot be read just then (another
     * program has it open, say) is not given up for the run: it is left alone for 30 s, then tried again.
     */
    @Test
    fun `a dropped font whose file cannot be read is tried again after a while`() {
        val file = TestFont.writeTo(File(dir, "unreadable.ttf"))
        val held = Typeface.createFromFile(file)
        val alias = held.families.first()
        val codePoint = TestFont.PRIVATE_USE.first { !DesktopFonts.installedFontHas(it, FontStyle.NORMAL) }
        val text = String(Character.toChars(codePoint))
        val paint = TextPaint().apply {
            setTypeface(held)
            setTextSize(20f)
        }
        (1..DesktopFonts.MAX_FILE_FONTS).forEach { TestFont.writeTo(File(dir, "push-$it.ttf")).let(DesktopFonts::register) }
        DesktopFonts.isLoaded(alias).shouldBeFalse()
        // The file is there but is not a font right now
        file.writeBytes(ByteArray(64) { 1 })

        var now = 0L
        val clock = DesktopFonts.nanoTime
        DesktopFonts.nanoTime = { now }
        try {
            val before = DesktopFonts.loadFailures
            (1..20).forEach { paint.hasGlyph(text).shouldBeFalse() }
            (DesktopFonts.loadFailures - before) shouldBe 1

            now += TimeUnit.SECONDS.toNanos(10)
            paint.hasGlyph(text).shouldBeFalse()
            (DesktopFonts.loadFailures - before) shouldBe 1

            now += TimeUnit.SECONDS.toNanos(25)
            paint.hasGlyph(text).shouldBeFalse()
            (DesktopFonts.loadFailures - before) shouldBe 2
        } finally {
            DesktopFonts.nanoTime = clock
        }

        // Readable again: it loads under its alias
        TestFont.writeTo(file)
        paint.hasGlyph(text).shouldBeTrue()
        DesktopFonts.isLoaded(alias).shouldBeTrue()
    }

    /** REVIEW_STEP_TEXT_DRAWING.md finding 20: threads reloading the same dropped font end with one font loaded. */
    @Test
    fun `threads loading a dropped font at once keep one font for it`() {
        val file = TestFont.writeTo(File(dir, "contended.ttf"))
        val alias = DesktopFonts.register(file)!!
        (1..DesktopFonts.MAX_FILE_FONTS).forEach { TestFont.writeTo(File(dir, "flush2-$it.ttf")).let(DesktopFonts::register) }
        DesktopFonts.isLoaded(alias).shouldBeFalse()
        val pool = Executors.newFixedThreadPool(8)
        try {
            (1..8).map { pool.submit { DesktopFonts.ensureLoaded(alias) } }.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        DesktopFonts.isLoaded(alias).shouldBeTrue()
        DesktopFonts.fileFontCount shouldBe DesktopFonts.MAX_FILE_FONTS
    }

    @Test
    fun `characters no system font has are drawn with the font an extension loaded, as its fallback span does`() {
        // A private-use character only the extension's font has (the library's fallback span, which desktop drops)
        val codePoint = TestFont.PRIVATE_USE.first { !DesktopFonts.installedFontHas(it, FontStyle.NORMAL) }
        val text = "Note " + String(Character.toChars(codePoint))
        val system = TextPaint().apply {
            setTextSize(20f)
            setColor(BLACK)
        }
        val fallback = Typeface.createFromFile(TestFont.writeTo(File(dir, "fallback.ttf")))
        // The library's check: the paint's font lacks it, the fallback font has it
        system.hasGlyph(String(Character.toChars(codePoint))).shouldBeFalse()
        TextPaint(system).apply { setTypeface(fallback) }.hasGlyph(String(Character.toChars(codePoint))).shouldBeTrue()
        // The system's sans still draws the rest, the extension's font the character it lacks
        val layout = StaticLayout(text, system, 200, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
        val box = layout.laidOut!!.paragraph.getRectsForRange(5, 6, RectHeightMode.TIGHT, RectWidthMode.TIGHT).single().rect
        (box.right - box.left) shouldBe 10f
    }

    @Test
    fun `variation selectors and other invisible characters need no glyph of their own`() {
        // An ideographic variation selector after a Han character (Japanese names), an emoji presentation selector,
        // a tag character, a Mongolian free variation selector
        listOf("一\uDB40\uDD00", "a\uFE0F", "a\uFE00", "a\uDB40\uDC41", "a\u180B", "a\u034F").forEach { text ->
            layout(text).lines shouldBe 1
        }
        DesktopFonts.isBlank(0xE0100).shouldBeTrue()
        DesktopFonts.isBlank(0xFE0F).shouldBeTrue()
        DesktopFonts.isBlank(0x3164).shouldBeTrue()
        // Reserved, but default-ignorable (REVIEW_STEP_TEXT_DRAWING.md finding 14)
        DesktopFonts.isBlank(0x2065).shouldBeTrue()
        DesktopFonts.isBlank(0x4E00).shouldBeFalse()
    }

    @Test
    fun `last-resort fonts are known by every name they are packaged under`() {
        listOf("LastResort", ".LastResort", "Last Resort", "Last Resort High-Efficiency").forEach {
            DesktopFonts.isLastResort(it).shouldBeTrue()
        }
        DesktopFonts.isLastResort("Noto Sans").shouldBeFalse()
    }

    @Test
    fun `hasGlyph looks in the paint's font, then in the installed fonts`() {
        paint().hasGlyph("a").shouldBeTrue()
        paint().hasGlyph("͸").shouldBeFalse()
        paint().hasGlyph("").shouldBeFalse()
    }

    @Test
    fun `several interceptor threads lay out and draw at once, each page the same as alone`() {
        val texts = listOf("aaaa bbbb cccc", "一丁七万丈三上下", "אבג דהו", "a".repeat(40))
        fun page(text: String): ByteArray {
            val layout = layout(text)
            val bitmap = Bitmap.createBitmap(100, layout.getHeight(), Bitmap.Config.ARGB_8888)
            Canvas(bitmap).apply {
                drawColor(WHITE)
                layout.draw(this)
            }
            return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 0, it) }.toByteArray()
                .also { bitmap.recycle() }
        }
        val expected = texts.associateWith { page(it).contentHashCode() }
        val errors = Collections.synchronizedList(mutableListOf<Throwable>())
        val pool = Executors.newFixedThreadPool(8)
        val other = TestFont.writeTo(File(dir, "other.ttf"))
        repeat(8 * 25) { i ->
            pool.execute {
                runCatching {
                    // A font file loaded in the middle replaces the shared font collection while the others lay out
                    if (i == 100) Typeface.createFromFile(other)
                    val text = texts[i % texts.size]
                    page(text).contentHashCode() shouldBe expected.getValue(text)
                }.onFailure(errors::add)
            }
        }
        pool.shutdown()
        pool.awaitTermination(2, TimeUnit.MINUTES).shouldBeTrue()
        errors.shouldBeEmpty()
        // And the decoded page is the size the layout asked for
        BitmapFactory.decodeByteArray(page("aaaa bbbb cccc"), 0, page("aaaa bbbb cccc").size)!!.let {
            it.getWidth() shouldBe 100
            it.getHeight() shouldBe 40
        }
    }

    private companion object {
        const val BLACK = -0x1000000
        const val WHITE = -1
    }
}
