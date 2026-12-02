package android.text

import app.komikku.desktop.compat.NoFontForScript
import app.komikku.desktop.compat.text.DesktopFonts
import app.komikku.desktop.compat.unsupported
import org.jetbrains.skia.paragraph.Direction
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import kotlin.math.ceil
import org.jetbrains.skia.paragraph.Alignment as SkAlignment

/**
 * android-compat: `android.text.StaticLayout`, real behaviour for the text pages (ANSWER 023, step 1): the 7-argument
 * constructor Keiyoushi's text-interceptor library uses lays the text out with Skia's paragraph API at [width]
 * pixels, with the paint's typeface, size and colour, the alignment, and Android's line spacing (each line
 * `(descent - ascent) * spacingMult + spacingAdd`); `includePad` adds the font's top and bottom padding. Line breaks
 * need not match Android's; the text fits the width, a word longer than the width is broken, right-to-left and CJK
 * text come out in their order (the paragraph's direction is its first strong character's, as Android's default).
 * Spans are not applied (desktop text carries none). The library's fallback-font span is replaced by the font files
 * extensions loaded: when the system's fonts lack a character one of those files has, they join the families the text
 * is laid out with (`DesktopFonts.familiesFor`). When no font has the glyphs of some of the text, the constructor
 * throws [NoFontForScript] naming the script, so the page shows the "drawn as text" state, not boxes.
 * [Builder.build] (speech-bubble overlays, step 2) still throws `UnsupportedOnDesktop`; [Builder]'s setters store.
 */
open class StaticLayout(
    source: CharSequence,
    paint: TextPaint,
    width: Int,
    align: Alignment,
    spacingMult: Float,
    spacingAdd: Float,
    includePad: Boolean,
) : Layout(source, paint, width, align, spacingMult, spacingAdd) {

    init {
        laidOut = layOut(source, paint, width, align, spacingMult, spacingAdd, includePad)
    }

    class Builder private constructor(
        private val source: CharSequence,
        private val start: Int,
        private val end: Int,
        private val paint: TextPaint,
        private var width: Int,
    ) {
        private var alignment = Alignment.ALIGN_NORMAL
        private var spacingAdd = 0f
        private var spacingMult = 1f
        private var includePad = true
        private var maxLines = Int.MAX_VALUE
        private var breakStrategy = 0
        private var hyphenationFrequency = 0

        fun setWidth(width: Int): Builder = apply { this.width = width }

        fun setAlignment(alignment: Alignment): Builder = apply { this.alignment = alignment }

        fun setLineSpacing(spacingAdd: Float, spacingMult: Float): Builder = apply {
            this.spacingAdd = spacingAdd
            this.spacingMult = spacingMult
        }

        fun setIncludePad(includePad: Boolean): Builder = apply { this.includePad = includePad }

        fun setMaxLines(maxLines: Int): Builder = apply { this.maxLines = maxLines }

        fun setBreakStrategy(breakStrategy: Int): Builder = apply { this.breakStrategy = breakStrategy }

        fun setHyphenationFrequency(hyphenationFrequency: Int): Builder = apply {
            this.hyphenationFrequency = hyphenationFrequency
        }

        fun build(): StaticLayout = unsupported("$CLASS\$Builder", "build")

        companion object {
            @JvmStatic
            fun obtain(source: CharSequence, start: Int, end: Int, paint: TextPaint, width: Int): Builder =
                Builder(source, start, end, paint, width)
        }
    }

    private companion object {
        const val CLASS = "android.text.StaticLayout"

        fun layOut(
            source: CharSequence,
            paint: TextPaint,
            width: Int,
            align: Alignment,
            spacingMult: Float,
            spacingAdd: Float,
            includePad: Boolean,
        ): LaidOutText {
            require(width >= 0) { "Layout: $width < 0" }
            val text = source.toString()
            val fontStyle = paint.textFontStyleForLayout()
            val families = DesktopFonts.familiesFor(text, paint.textFamilies(), fontStyle)
            val metrics = DesktopFonts.metrics(paint.textFamilies(), fontStyle, paint.getTextSize())
            val lineHeight = ((metrics.descent - metrics.ascent) * spacingMult + spacingAdd).takeIf { it > 0f }
            val paragraph = paint.toSkia().use { foreground ->
                paint.textStyle(lineHeight, foreground, families).use { textStyle ->
                    ParagraphStyle().use { style ->
                        style.textStyle = textStyle
                        style.direction = direction(text)
                        style.alignment = when (align) {
                            Alignment.ALIGN_NORMAL -> SkAlignment.START
                            Alignment.ALIGN_OPPOSITE -> SkAlignment.END
                            Alignment.ALIGN_CENTER -> SkAlignment.CENTER
                        }
                        DesktopFonts.withCollection { collection ->
                            ParagraphBuilder(style, collection).use { builder ->
                                builder.pushStyle(textStyle).addText(text).popStyle()
                                builder.build().also { it.layout(width.toFloat()) }
                            }
                        }
                    }
                }
            }
            (
                paragraph.unresolvedCodepoints.firstOrNull { !DesktopFonts.isBlank(it) }
                    ?: DesktopFonts.firstMissing(text, families, fontStyle)
                )?.let { codePoint ->
                paragraph.close()
                throw NoFontForScript(CLASS, "<init>", DesktopFonts.scriptName(codePoint), codePoint)
            }
            val top = if (includePad) metrics.ascent - metrics.top else 0f
            val bottom = if (includePad) metrics.bottom - metrics.descent else 0f
            return LaidOutText(paragraph, ceil(paragraph.height + top + bottom).toInt(), top, paragraph.lineNumber)
        }

        /** Android's default text direction (first strong character, left to right without one). */
        fun direction(text: String): Direction {
            var index = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                when (Character.getDirectionality(codePoint)) {
                    Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return Direction.LTR
                    Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return Direction.RTL
                }
                index += Character.charCount(codePoint)
            }
            return Direction.LTR
        }
    }
}
