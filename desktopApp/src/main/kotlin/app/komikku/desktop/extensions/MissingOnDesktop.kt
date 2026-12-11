package app.komikku.desktop.extensions

import android.content.Context
import app.komikku.desktop.ui.reader.UnsupportedPage
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.kmk.KMR
import tachiyomi.core.common.i18n.stringResource as contextString

/**
 * What an extension's failure says it needs and the desktop app does not have (INSTRUCTION 037, point 4): a converted
 * APK extension fails with a `LinkageError` (`NoClassDefFoundError`, `NoSuchMethodError`, ...) or the compat layer's
 * `UnsupportedOnDesktop` when its code reaches a class or member the compat layer lacks. A source's failed row then
 * says so in one line naming it, instead of a bare `NoClassDefFoundError: a/b/C`, and the log names it in the form
 * `desktop/android-compat/COMPAT_REGISTRY.md` uses (dotted class name, `Class.member`), so a user's log tells what
 * to add.
 */
object MissingOnDesktop {

    /**
     * The class or member [error] (its causes, or the errors suppressed into them) names as missing, e.g.
     * `android.graphics.Matrix` or `android.graphics.Paint.measureText(String)`; null for any other failure.
     */
    fun of(error: Throwable): String? {
        UnsupportedPage.of(error)?.let { return it.needs }
        val seen = HashSet<Throwable>()
        val queue = ArrayDeque(listOf(error))
        while (queue.isNotEmpty()) {
            val e = queue.removeFirst()
            if (!seen.add(e)) continue
            missingName(e)?.let { return it }
            e.cause?.let(queue::add)
            queue.addAll(e.suppressed)
        }
        return null
    }

    /**
     * The one-line message for a source whose call failed with [error] because of something missing on desktop,
     * logged once per call with [sourceName]; null for any other failure (the caller shows the error's own message).
     */
    fun message(context: Context, error: Throwable, sourceName: String): String? {
        val needs = of(error) ?: return null
        logcat(LogPriority.WARN) { "Missing on desktop: `$needs` (needed by the source $sourceName)" }
        return context.contextString(KMR.strings.desktop_source_needs_missing, needs)
    }

    private fun missingName(e: Throwable): String? = when (e) {
        // A class initialiser that failed earlier is not a missing class
        is NoClassDefFoundError -> e.message?.takeUnless { it.startsWith("Could not initialize class") }?.toClassName()
        is ClassNotFoundException -> e.message?.toClassName()
        // A VerifyError names no missing symbol; the extension's code itself is broken
        is VerifyError -> null
        // NoSuchMethodError / NoSuchFieldError / AbstractMethodError / IncompatibleClassChangeError
        is LinkageError -> e.message?.trim()?.removeSurrounding("'")?.takeIf { it.isNotEmpty() }
        else -> null
    }

    private fun String.toClassName(): String = trim().replace('/', '.')
}
