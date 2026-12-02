package android.graphics

import app.komikku.desktop.compat.text.DesktopFonts
import org.jetbrains.skia.FontStyle
import java.io.File

/**
 * android-compat: `android.graphics.Typeface`, real behaviour (ANSWER 023, step 1). A typeface is a family name and a
 * style; text layout resolves it through the system's fonts ([DesktopFonts.families]: `sans-serif` is the platform's
 * default sans, then any installed font that has a character). [createFromFile] reads the font file with Skia and
 * adds it to the fonts text is laid out with; a file that is not a font throws, as on Android.
 */
open class Typeface private constructor(
    private val familyName: String,
    private val style: Int,
    private val file: File? = null,
) {

    open fun getStyle(): Int = style

    fun isBold(): Boolean = style and BOLD != 0

    fun isItalic(): Boolean = style and ITALIC != 0

    /**
     * The families text layout tries for this typeface, first found wins. A typeface made from a font file loads it
     * again first if the cap on loaded files dropped it ([DesktopFonts.ensureLoaded]).
     */
    internal val families: Array<String>
        get() {
            if (file != null) DesktopFonts.ensureLoaded(familyName)
            return DesktopFonts.families(familyName)
        }

    /** Skia's style for this typeface. */
    internal val fontStyle: FontStyle get() = DesktopFonts.fontStyle(style)

    override fun toString(): String = "Typeface(${file?.name ?: familyName}, style=$style)"

    companion object {
        const val NORMAL = 0
        const val BOLD = 1
        const val ITALIC = 2
        const val BOLD_ITALIC = 3

        private const val SANS = "sans-serif"

        @JvmField val DEFAULT = Typeface(SANS, NORMAL)

        @JvmField val DEFAULT_BOLD = Typeface(SANS, BOLD)

        @JvmField val SANS_SERIF = Typeface(SANS, NORMAL)

        @JvmField val SERIF = Typeface("serif", NORMAL)

        @JvmField val MONOSPACE = Typeface("monospace", NORMAL)

        /** [family] (the default one when `null`) in [style]. */
        @JvmStatic
        fun create(family: Typeface?, style: Int): Typeface {
            val base = family ?: DEFAULT
            val wanted = style and BOLD_ITALIC
            return when {
                base.style == wanted -> base
                base.file == null && base.familyName == SANS && wanted == NORMAL -> DEFAULT
                base.file == null && base.familyName == SANS && wanted == BOLD -> DEFAULT_BOLD
                else -> Typeface(base.familyName, wanted, base.file)
            }
        }

        @JvmStatic
        fun create(familyName: String?, style: Int): Typeface = create(familyName?.let { Typeface(it, NORMAL) }, style)

        @JvmStatic
        fun defaultFromStyle(style: Int): Typeface = create(DEFAULT, style)

        /**
         * The font in [file], added to the fonts text is laid out with. A missing file, or one that is not a font,
         * throws as on Android.
         */
        @JvmStatic
        fun createFromFile(file: File): Typeface {
            if (!file.exists()) throw RuntimeException("Font asset not found ${file.absolutePath}")
            val alias = DesktopFonts.register(file) ?: throw RuntimeException("native typeface cannot be made")
            return Typeface(alias, NORMAL, file)
        }

        @JvmStatic
        fun createFromFile(path: String): Typeface = createFromFile(File(path))
    }
}
