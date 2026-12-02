package app.komikku.desktop.compat

/**
 * Thrown by a `:desktop:android-compat` member that cannot work on desktop and would mislead if it did nothing (the
 * compat layer policy, `desktop/android-compat/COMPAT_REGISTRY.md`). The extension loader turns it into the
 * extension's "unsupported on desktop: needs …" state, with [needs] as what is missing. The message always starts with
 * `android-compat:` so gaps are easy to find in logs.
 */
open class UnsupportedOnDesktop(
    /** The compat class, e.g. `android.os.Looper`. */
    val className: String,
    /** The member, e.g. `loop()`. */
    val member: String,
    message: String = "android-compat: $className.$member is not supported on desktop",
) : UnsupportedOperationException(message) {

    /** `<class>.<member>`, as the Extensions tab shows it. */
    val needs: String get() = "$className.$member"
}

/** Throws [UnsupportedOnDesktop] for [member] of [className]. */
fun unsupported(className: String, member: String): Nothing = throw UnsupportedOnDesktop(className, member)

/**
 * Thrown when text is laid out ([className].[member], e.g. `android.text.StaticLayout.<init>`) and no font installed
 * on this computer has the glyphs of some of it (ANSWER 023): the page would show boxes, so it shows the reader's
 * "drawn as text" state naming [script] instead. [script] is the script's name in the default locale (e.g. "Hangul"),
 * [codePoint] the first character no font has.
 */
class NoFontForScript(
    className: String,
    member: String,
    val script: String,
    val codePoint: Int,
) : UnsupportedOnDesktop(
    className,
    member,
    "android-compat: no installed font has the glyphs of $script text (U+%04X) in $className.$member".format(codePoint),
)
