package android.graphics

import java.io.File

/**
 * android-compat: `android.graphics.Typeface`, type only (INSTRUCTION 021, F2). A typeface keeps its family name, its
 * style and, for [createFromFile], its file; nothing reads a font, because text is neither measured nor drawn on
 * desktop yet ([Paint]'s measuring members and `StaticLayout` throw `UnsupportedOnDesktop`).
 */
open class Typeface private constructor(
    private val familyName: String,
    private val style: Int,
    private val file: File? = null,
) {

    open fun getStyle(): Int = style

    fun isBold(): Boolean = style and BOLD != 0

    fun isItalic(): Boolean = style and ITALIC != 0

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

        /** A font file, kept but not read; a missing file throws as on Android. */
        @JvmStatic
        fun createFromFile(file: File): Typeface {
            if (!file.exists()) throw RuntimeException("Font asset not found ${file.absolutePath}")
            return Typeface(file.nameWithoutExtension, NORMAL, file)
        }

        @JvmStatic
        fun createFromFile(path: String): Typeface = createFromFile(File(path))
    }
}
