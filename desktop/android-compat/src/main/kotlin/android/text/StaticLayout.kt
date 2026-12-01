package android.text

import app.komikku.desktop.compat.unsupported

/**
 * android-compat: `android.text.StaticLayout`, type only (INSTRUCTION 021, F2). Making a layout breaks the text into
 * lines, which measures it: the constructor and [Builder.build] throw `UnsupportedOnDesktop`, which the reader shows as
 * a page "drawn as text". [Builder]'s setters store their values.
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
        unsupported(CLASS, "<init>")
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
    }
}
