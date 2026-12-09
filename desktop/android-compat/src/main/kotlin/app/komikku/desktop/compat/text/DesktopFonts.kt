package app.komikku.desktop.compat.text

import app.komikku.desktop.compat.DesktopLog
import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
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

    /**
     * A font file an extension loaded: the alias text styles know it by, its typeface, and the file's state. [lastUsed]
     * is a tick of [clock], bumped by [touch] each time the font is used; it decides which file the cap drops.
     */
    private class FileFont(val alias: String, val typeface: SkTypeface, val modified: Long, val length: Long) {
        @Volatile
        var lastUsed: Long = clock.incrementAndGet()

        fun touch() {
            lastUsed = clock.incrementAndGet()
        }
    }

    /** Ticks for [FileFont.lastUsed]: one per use, so no two fonts share a value. */
    private val clock = AtomicLong()

    /** Font files an extension loaded, by canonical path (guarded by [lock]). The cap drops the least recently *used*. */
    private val files = HashMap<String, FileFont>(16)

    /** The alias of every path ever loaded, so a file loaded again after it was dropped keeps it (guarded by [lock]). */
    private val aliases = HashMap<String, String>()

    /** The path of every alias, the reverse of [aliases] (guarded by [lock]). */
    private val paths = HashMap<String, String>()

    /**
     * The state (modification time, length) a font file was in when it last failed to load, and when, by canonical
     * path, so a file that is gone is not opened again for every `hasGlyph` call until it changes or reappears (guarded
     * by [lock]). A file that is there but could not be read (another program had it open, say) is tried again after
     * [RETRY_FAILED_NANOS]: an extension makes its typeface once, so giving up would lose its font for the whole run
     * (REVIEW_STEP_TEXT_DRAWING.md finding 22).
     */
    private val failed = HashMap<String, FailedLoad>()

    private data class FailedLoad(val modified: Long, val length: Long, val at: Long)

    /** How long a font file that exists but failed to load is left alone before it is tried again. */
    private const val RETRY_FAILED_NANOS = 30_000_000_000L

    /** The clock for [failed] (tests replace it). */
    @Volatile
    internal var nanoTime: () -> Long = System::nanoTime

    /** The aliases of [files], in the order they were added (replaced as a whole under [lock]). */
    @Volatile
    private var fileAliases: Array<String> = emptyArray()

    /**
     * The fonts of [files] by alias: an immutable snapshot replaced as a whole under [lock], so the hot paths find a
     * font to [FileFont.touch] without taking the lock.
     */
    @Volatile
    private var byAlias: Map<String, FileFont> = emptyMap()

    /** The typefaces families in a style resolve to, by [key] (cleared when the collection is rebuilt). */
    private val resolved = java.util.concurrent.ConcurrentHashMap<String, Array<SkTypeface>>()

    /** How many times a font file failed to load (tests). */
    @Volatile
    internal var loadFailures = 0
        private set

    /**
     * Adds the font in [file]; returns the alias its family is known by in text styles, or `null` when the file cannot
     * be read or is not a font. The file is read into memory, so no file stays open or mapped (Windows does not delete a
     * mapped file: an extension's data folder could not be removed). One entry per canonical path: loading the same
     * file again returns its alias, and a file changed since (modification time or length) replaces its typeface under
     * the same alias (a paragraph laid out with the old one keeps its own reference). At most [MAX_FILE_FONTS] files
     * are kept; the least recently used one is dropped first (a font is used when it is loaded again, when its
     * `Typeface` is used ([ensureLoaded]) and when text falls back to it ([familiesFor])), and loading it again brings
     * it back under its alias: a `Typeface` made from the file does that itself when it is used again.
     */
    fun register(file: java.io.File): String? {
        val path = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        val modified = file.lastModified()
        val length = file.length()
        synchronized(lock) {
            files[path]?.let {
                if (it.modified == modified && it.length == length) {
                    it.touch()
                    return it.alias
                }
            }
        }
        val typeface = runCatching { file.readBytes() }.getOrNull()
            ?.let { bytes -> Data.makeFromBytes(bytes).use { manager.makeFromData(it, 0) } }
        if (typeface == null) {
            synchronized(lock) {
                loadFailures++
                // Logged once per state of the file: the same failure again stays quiet (finding 19)
                val previous = failed.put(path, FailedLoad(modified, length, nanoTime()))
                if (previous == null || previous.modified != modified || previous.length != length) {
                    DesktopLog.log(DesktopLog.WARN, "DesktopFonts", "Cannot load the font file $path; it is tried again when it changes, or in ${RETRY_FAILED_NANOS / 1_000_000_000} s while it is there")
                }
            }
            return null
        }
        return synchronized(lock) {
            failed.remove(path)
            // Another thread loaded the same file while this one read it: keep its font (finding 20)
            files[path]?.let {
                if (it.modified == modified && it.length == length) {
                    it.touch()
                    return@synchronized it.alias
                }
            }
            val alias = aliases.getOrPut(path) { "komikku-file-font-${aliases.size + 1}" }
            paths[alias] = path
            files[path] = FileFont(alias, typeface, modified, length)
            while (files.size > MAX_FILE_FONTS) {
                files.remove(files.entries.minBy { it.value.lastUsed }.key)
            }
            fileAliases = files.values.sortedBy { it.alias.substringAfterLast('-').toInt() }.map { it.alias }.toTypedArray()
            byAlias = files.values.associateBy { it.alias }
            collection = null
            resolved.clear()
            alias
        }
    }

    /**
     * Marks the font of [alias] as used, and loads its file again if the cap dropped it (REVIEW_STEP_TEXT_DRAWING.md
     * finding 11): an extension loads its font once per source (`by lazy`) and keeps the `Typeface`, which would
     * otherwise lose its font for the rest of the run. The memory stays bounded: loading it drops the least recently
     * used other file. Nothing happens for an alias that is unknown, or whose file is gone and has not changed since
     * the last failed attempt (finding 19: one failed open, not one per character), unless the file is there and
     * [RETRY_FAILED_NANOS] have passed (finding 22).
     */
    fun ensureLoaded(alias: String) {
        byAlias[alias]?.let {
            it.touch()
            return
        }
        val (path, failedState) = synchronized(lock) { paths[alias]?.let { it to failed[it] } } ?: return
        val file = java.io.File(path)
        if (failedState != null &&
            failedState.modified == file.lastModified() &&
            failedState.length == file.length() &&
            (!file.exists() || nanoTime() - failedState.at < RETRY_FAILED_NANOS)
        ) {
            return
        }
        register(file)
    }

    /** How many font files are kept at most (a CJK font is 10 to 20 MB in memory). */
    const val MAX_FILE_FONTS = 16

    /** Whether the font of [alias] is loaded right now, without loading it (tests). */
    internal fun isLoaded(alias: String): Boolean = alias in byAlias

    /** The number of font files kept (tests). */
    internal val fileFontCount: Int get() = synchronized(lock) { files.size }

    /** Runs [block] with the shared font collection, holding its lock (see the class comment). */
    fun <T> withCollection(block: (FontCollection) -> T): T = synchronized(lock) {
        val current = collection ?: FontCollection().apply {
            val provider = TypefaceFontProvider()
            files.values.forEach { provider.registerTypeface(it.typeface, it.alias) }
            setAssetFontManager(provider)
            setDefaultFontManager(manager)
            setEnableFallback(true)
        }.also { collection = it }
        block(current)
    }

    /**
     * The typefaces [families] in [style] resolve to, in order (Skia's paragraph tries each of them for every character
     * before the system's fallback). Cached, so a lookup per character (`Paint.hasGlyph`) takes the lock only once per
     * family list and style.
     */
    private fun typefaces(families: Array<String>, style: FontStyle): Array<SkTypeface> =
        resolved[key(families, style)] ?: withCollection { collection ->
            collection.findTypefaces(families, style).filterNotNull().toTypedArray().also { resolved[key(families, style)] = it }
        }

    private fun key(families: Array<String>, style: FontStyle) = families.joinToString("\n") + "\n" + style.weight.value + "/" + style.slant

    /** The font [families] in [style] resolve to first: the one a line's height comes from. */
    private fun primary(families: Array<String>, style: FontStyle): SkTypeface? =
        typefaces(families, style).firstOrNull() ?: withCollection { it.defaultFallback() }

    /** Ascent (negative), descent and the top and bottom of the font [families] in [style] at [size]. */
    fun metrics(families: Array<String>, style: FontStyle, size: Float): LineMetrics {
        val font = Font(primary(families, style), size)
        try {
            val metrics = font.metrics
            return LineMetrics(top = metrics.top, ascent = metrics.ascent, descent = metrics.descent, bottom = metrics.bottom)
        } finally {
            font.close()
        }
    }

    data class LineMetrics(val top: Float, val ascent: Float, val descent: Float, val bottom: Float)

    /**
     * Whether every character of [text] has a glyph in the fonts [families] in [style] resolve to, or else in an
     * installed font (Android's `Paint.hasGlyph` looks through the system's fallback fonts too). Whitespace counts as
     * drawable.
     */
    fun hasGlyphs(text: String, families: Array<String>, style: FontStyle): Boolean =
        text.isNotEmpty() && firstMissing(text, families, style) == null

    /**
     * The first character of [text] that neither the fonts [families] in [style] resolve to nor any installed font
     * draws, or `null`. A last-resort font (macOS's `LastResort`, which draws a box naming the block for any character)
     * does not count: its glyphs are the boxes the "drawn as text" state replaces.
     */
    fun firstMissing(text: String, families: Array<String>, style: FontStyle): Int? {
        val typefaces = typefaces(families, style)
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            index += Character.charCount(codePoint)
            if (isBlank(codePoint) || typefaces.any { it.has(codePoint) }) continue
            if (!installedFontHas(codePoint, style)) return codePoint
        }
        return null
    }

    /**
     * The families to lay [text] out with: [families], and after them the font files extensions loaded when some
     * character of [text] is in none of the fonts [families] resolve to nor in any installed font, but in one of those
     * files. That is what the text-interceptor library's fallback span does on Android: it sets the extension's
     * downloaded font for exactly the characters no system font has (its `hasGlyph` check), and the span itself is not
     * kept on desktop. Text the system's fonts cover is laid out with them, as on Android.
     */
    fun familiesFor(text: String, families: Array<String>, style: FontStyle): Array<String> {
        val aliases = fileAliases.filter { it !in families }
        if (aliases.isEmpty()) return families
        val missing = firstMissing(text, families, style) ?: return families
        val withFiles = families + aliases
        if (typefaces(withFiles, style).none { it.has(missing) }) return families
        // The files that have the character are in use (what the cap drops last)
        val fonts = byAlias
        aliases.forEach { alias -> fonts[alias]?.takeIf { it.typeface.has(missing) }?.touch() }
        return withFiles
    }

    private fun SkTypeface.has(codePoint: Int) = getUTF32Glyph(codePoint) != 0.toShort()

    /** Fallback lookups by code point and style (bold and italic bits), which the system answers slowly. */
    private val fallbacks = java.util.concurrent.ConcurrentHashMap<Long, Boolean>()

    /** Whether an installed font (not a last-resort one) has [codePoint] in [style]. */
    internal fun installedFontHas(codePoint: Int, style: FontStyle): Boolean {
        val key = (codePoint.toLong() shl 8) or ((if (style.weight.value >= 600) 1L else 0L) or (if (style.slant != org.jetbrains.skia.FontSlant.UPRIGHT) 2L else 0L))
        return fallbacks.getOrPut(key) {
            val typeface = manager.matchFamilyStyleCharacter(null, style, null, codePoint)
            typeface != null && !isLastResort(typeface.familyName) && typeface.has(codePoint)
        }
    }

    /**
     * A last-resort font, which draws a box naming the block for any character: macOS's `LastResort`, the Unicode
     * Consortium's "Last Resort" and "Last Resort High-Efficiency" that some Linux distributions package.
     */
    internal fun isLastResort(family: String): Boolean =
        family.lowercase().filter { it.isLetterOrDigit() }.startsWith("lastresort")

    /** Whether the system's fonts can draw every character of [text] (the self-test's report of scripts). */
    fun canDraw(text: String): Boolean = hasGlyphs(text, families("sans-serif"), FontStyle.NORMAL)

    /**
     * Lays [text] out with the default sans at [size] and [width] without the glyph check `StaticLayout` makes: its line
     * count and height. For the self-test, where it shows that text shaping and line breaking (Skia's ICU data) work in
     * the packaged runtime whatever fonts the machine has.
     */
    fun probeLayout(text: String, width: Float, size: Float = 20f): Pair<Int, Float> =
        probe(text, size) { paragraph ->
            paragraph.layout(width)
            paragraph.lineNumber to paragraph.height
        }

    /**
     * Builds a paragraph of [text] in the default sans at [size], without the glyph check `StaticLayout` makes, and runs
     * [block] on it under the font lock (laying a paragraph out uses the collection's caches); the paragraph is closed
     * afterwards. For the self-test's checks of line breaking.
     */
    fun <T> probe(text: String, size: Float = 20f, block: (Paragraph) -> T): T = TextStyle().use { textStyle ->
        textStyle.fontFamilies = families("sans-serif")
        textStyle.fontSize = size
        ParagraphStyle().use { style ->
            style.textStyle = textStyle
            withCollection { collection ->
                ParagraphBuilder(style, collection).use { builder ->
                    builder.pushStyle(textStyle).addText(text).popStyle()
                    builder.build().use(block)
                }
            }
        }
    }

    /**
     * Whitespace, controls, format characters (joiners, marks of direction) and Unicode's other default-ignorable code
     * points (variation selectors, tags, Hangul fillers, …): none needs a glyph of its own, so a font without one does
     * not make the text undrawable.
     */
    fun isBlank(codePoint: Int): Boolean = Character.isWhitespace(codePoint) || Character.isISOControl(codePoint) ||
        Character.getType(codePoint) == Character.FORMAT.toInt() || codePoint == 0xFFFC ||
        DEFAULT_IGNORABLE.any { codePoint in it }

    /**
     * Unicode's `Default_Ignorable_Code_Point` ranges (DerivedCoreProperties.txt) the checks above can miss: characters
     * that are not format characters, and reserved code points. Ranges are listed whole, so a few format characters are
     * in it too (U+1D173 to U+1D17A).
     */
    private val DEFAULT_IGNORABLE = listOf(
        0x034F..0x034F, // combining grapheme joiner
        0x115F..0x1160, // Hangul fillers
        0x17B4..0x17B5, // Khmer inherent vowels
        0x180B..0x180F, // Mongolian free variation selectors
        0x2065..0x2065, // reserved among the invisible operators
        0x3164..0x3164, // Hangul filler
        0xFE00..0xFE0F, // variation selectors
        0xFFA0..0xFFA0, // halfwidth Hangul filler
        0xFFF0..0xFFF8, // reserved
        0x1D173..0x1D17A, // musical formatting
        0xE0000..0xE0FFF, // tags and variation selectors supplement
    )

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

    /**
     * Whether [codePoint]'s script has a name worth showing ("Hangul", "Arabic"): not for private-use and unassigned
     * code points ("Unknown") nor for combining marks that take their script from the base letter ("Inherited"),
     * which no font can be installed for by name. The sentence for those names the code point instead.
     */
    fun hasScriptName(codePoint: Int): Boolean = Character.UnicodeScript.of(codePoint).let {
        it != Character.UnicodeScript.UNKNOWN && it != Character.UnicodeScript.INHERITED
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
