package app.komikku.desktop.compat.text

import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider
import java.util.Locale
import org.jetbrains.skia.Typeface as SkTypeface

/**
 * The fonts text layout draws with (ANSWER 023, step 1): the system's, through Skia's font manager, never a bundled
 * font. A family resolves through a fallback chain: the families Android's name stands for on this platform
 * ([families]: the platform's default sans for `sans-serif`), then the system's default font, then, character by
 * character, whatever installed font has the glyph (Skia's font fallback, which is how a Japanese or Korean note finds
 * a CJK font). Font files an extension loads (`Typeface.createFromFile`) are added under an alias ([register]).
 *
 * Threads: fonts are shared read-only. The font collection is shared too, but Skia's collection caches the typefaces
 * it found without a lock, so building and laying out a paragraph holds [withCollection]'s lock (a text page is laid
 * out in milliseconds; painting a laid-out paragraph does not take the lock). A registered file replaces the
 * collection with a new one, so a collection never changes while it is used.
 */
object DesktopFonts {

    private val lock = Any()

    /** Font files an extension loaded, by alias (guarded by [lock]). */
    private val registered = LinkedHashMap<String, SkTypeface>()

    /** Guarded by [lock]; rebuilt after [register]. */
    private var collection: FontCollection? = null

    /** The system's fonts. */
    val manager: FontMgr by lazy { FontMgr.default }

    private val os = System.getProperty("os.name").orEmpty().lowercase()

    /** The platform's default sans-serif families, first found wins; Skia's own default font after them. */
    private val sans: List<String> = when {
        "mac" in os -> listOf("Helvetica Neue", "Helvetica", "Arial")
        "win" in os -> listOf("Segoe UI", "Arial", "Tahoma")
        else -> listOf("Noto Sans", "DejaVu Sans", "Liberation Sans", "Cantarell", "sans-serif")
    }

    private val serif: List<String> = when {
        "mac" in os -> listOf("Times New Roman", "Times", "Georgia")
        "win" in os -> listOf("Times New Roman", "Georgia", "Cambria")
        else -> listOf("Noto Serif", "DejaVu Serif", "Liberation Serif", "serif")
    }

    private val monospace: List<String> = when {
        "mac" in os -> listOf("Menlo", "Monaco", "Courier New")
        "win" in os -> listOf("Consolas", "Cascadia Mono", "Courier New")
        else -> listOf("Noto Sans Mono", "DejaVu Sans Mono", "Liberation Mono", "monospace")
    }

    /** The families to try for Android's family name [family] (`sans-serif`, `serif`, `monospace`, or a name). */
    fun families(family: String): Array<String> = when (family.lowercase()) {
        "sans-serif", "sans", "default" -> sans
        "serif" -> serif + sans
        "monospace" -> monospace + sans
        else -> listOf(family) + sans
    }.toTypedArray()

    /** Skia's style for Android's typeface style bits (bold 1, italic 2). */
    fun fontStyle(style: Int): FontStyle = when (style and 3) {
        1 -> FontStyle.BOLD
        2 -> FontStyle.ITALIC
        3 -> FontStyle.BOLD_ITALIC
        else -> FontStyle.NORMAL
    }

    /** Aliases of the font files already added, by path and modification time (guarded by [lock]). */
    private val files = HashMap<String, String>()

    /**
     * Adds the font in [file] (read once per path and modification time, so an extension that loads its font for
     * every page does not grow the collection); returns the alias its family is known by in text styles, or `null`
     * when the file is not a font.
     */
    fun register(file: java.io.File): String? = synchronized(lock) {
        val key = "${file.absolutePath}:${file.lastModified()}"
        files[key]?.let { return it }
        val typeface = manager.makeFromFile(file.absolutePath, 0) ?: return null
        "komikku-file-font-${registered.size + 1}".also {
            registered[it] = typeface
            files[key] = it
            collection = null
        }
    }

    /** Runs [block] with the shared font collection, holding its lock (see the class comment). */
    fun <T> withCollection(block: (FontCollection) -> T): T = synchronized(lock) {
        val current = collection ?: FontCollection().apply {
            val provider = TypefaceFontProvider()
            registered.forEach { (alias, typeface) -> provider.registerTypeface(typeface, alias) }
            setAssetFontManager(provider)
            setDefaultFontManager(manager)
            setEnableFallback(true)
        }.also { collection = it }
        block(current)
    }

    /** The font [families] in [style] resolve to first: the one a line's height comes from. */
    fun primary(collection: FontCollection, families: Array<String>, style: FontStyle): SkTypeface? =
        collection.findTypefaces(families, style).firstOrNull() ?: collection.defaultFallback()

    /** Ascent (negative), descent and the top and bottom of the font [families] in [style] at [size]. */
    fun metrics(families: Array<String>, style: FontStyle, size: Float): LineMetrics = withCollection { collection ->
        val font = Font(primary(collection, families, style), size)
        try {
            val metrics = font.metrics
            LineMetrics(top = metrics.top, ascent = metrics.ascent, descent = metrics.descent, bottom = metrics.bottom)
        } finally {
            font.close()
        }
    }

    data class LineMetrics(val top: Float, val ascent: Float, val descent: Float, val bottom: Float)

    /**
     * Whether every character of [text] has a glyph in the font [families] in [style] resolve to, or else in an
     * installed font (Android's `Paint.hasGlyph` looks through the system's fallback fonts too). Whitespace counts as
     * drawable.
     */
    fun hasGlyphs(text: String, families: Array<String>, style: FontStyle): Boolean =
        text.isNotEmpty() && firstMissing(text, families, style) == null

    /**
     * The first character of [text] that neither the font [families] in [style] resolve to nor any installed font
     * draws, or `null`. A last-resort font (macOS's `LastResort`, which draws a box naming the block for any character)
     * does not count: its glyphs are the boxes the "drawn as text" state replaces.
     */
    fun firstMissing(text: String, families: Array<String>, style: FontStyle): Int? {
        val primary = withCollection { primary(it, families, style) }
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            index += Character.charCount(codePoint)
            if (isBlank(codePoint) || (primary != null && primary.getUTF32Glyph(codePoint) != 0.toShort())) continue
            if (!installedFontHas(codePoint, style)) return codePoint
        }
        return null
    }

    /** Fallback lookups by code point and style (bold and italic bits), which the system answers slowly. */
    private val fallbacks = java.util.concurrent.ConcurrentHashMap<Long, Boolean>()

    private fun installedFontHas(codePoint: Int, style: FontStyle): Boolean {
        val key = (codePoint.toLong() shl 8) or ((if (style.weight >= 600) 1L else 0L) or (if (style.slant != org.jetbrains.skia.FontSlant.UPRIGHT) 2L else 0L))
        return fallbacks.getOrPut(key) {
            val typeface = manager.matchFamilyStyleCharacter(null, style, null, codePoint)
            typeface != null && typeface.familyName !in LAST_RESORT && typeface.getUTF32Glyph(codePoint) != 0.toShort()
        }
    }

    private val LAST_RESORT = setOf("LastResort", ".LastResort", "Last Resort")

    /** Whether the system's fonts can draw every character of [text] (the self-test's report of scripts). */
    fun canDraw(text: String): Boolean = hasGlyphs(text, families("sans-serif"), FontStyle.NORMAL)

    /**
     * Lays [text] out with the default sans at [size] and [width] without the glyph check `StaticLayout` makes: its line
     * count and height. For the self-test, where it shows that text shaping and line breaking (Skia's ICU data) work in
     * the packaged runtime whatever fonts the machine has.
     */
    fun probeLayout(text: String, width: Float, size: Float = 20f): Pair<Int, Float> {
        val paragraph = TextStyle().use { textStyle ->
            textStyle.fontFamilies = families("sans-serif")
            textStyle.fontSize = size
            ParagraphStyle().use { style ->
                style.textStyle = textStyle
                withCollection { collection ->
                    ParagraphBuilder(style, collection).use { builder ->
                        builder.pushStyle(textStyle).addText(text).popStyle()
                        builder.build().also { it.layout(width) }
                    }
                }
            }
        }
        return paragraph.use { it.lineNumber to it.height }
    }

    /** Whitespace, controls and format characters (joiners, marks of direction): never drawn as a glyph. */
    fun isBlank(codePoint: Int): Boolean = Character.isWhitespace(codePoint) || Character.isISOControl(codePoint) ||
        Character.getType(codePoint) == Character.FORMAT.toInt() || codePoint == 0xFFFC

    /**
     * The name of [codePoint]'s script in [locale] ("Hangul", "Han", "Arabic"; "Emoji" or "Symbols" for the common
     * script), for the sentence that names the script no installed font has.
     */
    fun scriptName(codePoint: Int, locale: Locale = Locale.getDefault()): String {
        val script = Character.UnicodeScript.of(codePoint)
        val code = when (script) {
            Character.UnicodeScript.COMMON -> if (Character.isEmoji(codePoint)) "Zsye" else "Zsym"
            else -> ISO_15924[script]
        }
        val name = code?.let { runCatching { Locale.Builder().setScript(it).build().getDisplayScript(locale) }.getOrNull() }
        return name?.takeIf { it.isNotEmpty() && it != code }
            ?: script.name.lowercase().split('_').joinToString(" ") { word -> word.replaceFirstChar(Char::titlecase) }
    }

    private val ISO_15924 = mapOf(
        Character.UnicodeScript.LATIN to "Latn",
        Character.UnicodeScript.GREEK to "Grek",
        Character.UnicodeScript.CYRILLIC to "Cyrl",
        Character.UnicodeScript.ARMENIAN to "Armn",
        Character.UnicodeScript.HEBREW to "Hebr",
        Character.UnicodeScript.ARABIC to "Arab",
        Character.UnicodeScript.DEVANAGARI to "Deva",
        Character.UnicodeScript.BENGALI to "Beng",
        Character.UnicodeScript.TAMIL to "Taml",
        Character.UnicodeScript.TELUGU to "Telu",
        Character.UnicodeScript.THAI to "Thai",
        Character.UnicodeScript.LAO to "Laoo",
        Character.UnicodeScript.TIBETAN to "Tibt",
        Character.UnicodeScript.MYANMAR to "Mymr",
        Character.UnicodeScript.GEORGIAN to "Geor",
        Character.UnicodeScript.HANGUL to "Hang",
        Character.UnicodeScript.ETHIOPIC to "Ethi",
        Character.UnicodeScript.KHMER to "Khmr",
        Character.UnicodeScript.MONGOLIAN to "Mong",
        Character.UnicodeScript.HIRAGANA to "Hira",
        Character.UnicodeScript.KATAKANA to "Kana",
        Character.UnicodeScript.BOPOMOFO to "Bopo",
        Character.UnicodeScript.HAN to "Hani",
    )
}
