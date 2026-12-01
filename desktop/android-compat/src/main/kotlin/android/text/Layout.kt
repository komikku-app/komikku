package android.text

import android.graphics.Canvas
import app.komikku.desktop.compat.unsupported

/**
 * android-compat: `android.text.Layout`, type only (INSTRUCTION 021, F2). On desktop no layout is ever made (text is
 * not measured: [StaticLayout]'s constructor and `StaticLayout.Builder.build()` throw `UnsupportedOnDesktop`), so the
 * members that report on laid-out text or draw it throw it too.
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

    fun getText(): CharSequence = text

    fun getPaint(): TextPaint = paint

    fun getWidth(): Int = width

    fun getAlignment(): Alignment = alignment

    fun getSpacingMultiplier(): Float = spacingMultiplier

    fun getSpacingAdd(): Float = spacingAdd

    open fun getHeight(): Int = unsupported(CLASS, "getHeight")

    open fun getLineCount(): Int = unsupported(CLASS, "getLineCount")

    open fun getLineTop(line: Int): Int = unsupported(CLASS, "getLineTop")

    open fun getLineBottom(line: Int): Int = unsupported(CLASS, "getLineBottom")

    open fun getLineWidth(line: Int): Float = unsupported(CLASS, "getLineWidth")

    open fun draw(canvas: Canvas): Unit = unsupported(CLASS, "draw")

    private companion object {
        const val CLASS = "android.text.Layout"
    }
}
