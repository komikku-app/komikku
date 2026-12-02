package android.text

import android.graphics.Canvas
import app.komikku.desktop.compat.unsupported
import org.jetbrains.skia.paragraph.Paragraph

/**
 * android-compat: `android.text.Layout`, real behaviour for what drawing a text page needs (ANSWER 023, step 1): a
 * layout made by [StaticLayout] holds its text laid out by Skia at its width ([getHeight], [draw]). The members only
 * speech-bubble overlays and captions need (step 2: [getLineCount], [getLineTop], [getLineBottom], [getLineWidth])
 * still throw `UnsupportedOnDesktop`.
 */
abstract class Layout protected constructor(
    private val text: CharSequence,
    private val paint: TextPaint,
    private val width: Int,
    private val alignment: Alignment,
    private val spacingMultiplier: Float,
    private val spacingAdd: Float,
) {

    enum class Alignment { ALIGN_NORMAL, ALIGN_OPPOSITE, ALIGN_CENTER }

    /** The laid-out text, set by [StaticLayout]; `null` for a subclass the compat layer does not lay out. */
    internal var laidOut: LaidOutText? = null

    fun getText(): CharSequence = text

    fun getPaint(): TextPaint = paint

    fun getWidth(): Int = width

    fun getAlignment(): Alignment = alignment

    fun getSpacingMultiplier(): Float = spacingMultiplier

    fun getSpacingAdd(): Float = spacingAdd

    /** The laid-out text's height in pixels, the padding of `includePad` included. */
    open fun getHeight(): Int = laidOut?.height ?: unsupported(CLASS, "getHeight")

    open fun getLineCount(): Int = unsupported(CLASS, "getLineCount")

    open fun getLineTop(line: Int): Int = unsupported(CLASS, "getLineTop")

    open fun getLineBottom(line: Int): Int = unsupported(CLASS, "getLineBottom")

    open fun getLineWidth(line: Int): Float = unsupported(CLASS, "getLineWidth")

    /** Draws the text on [canvas] with its top left at the canvas's origin (its matrix and clip apply). */
    open fun draw(canvas: Canvas) {
        val laidOut = laidOut ?: unsupported(CLASS, "draw")
        canvas.drawParagraph(laidOut.paragraph, 0f, laidOut.top)
    }

    /**
     * Skia's [paragraph], freed by Skia's cleaner with this layout; [top] is where its first line starts ([height] and
     * [top] include `includePad`'s padding); [lineCount] for tests (step 2 makes [getLineCount] real).
     */
    internal class LaidOutText(val paragraph: Paragraph, val height: Int, val top: Float, val lineCount: Int)

    private companion object {
        const val CLASS = "android.text.Layout"
    }
}
