package android.text

import android.graphics.Paint

/**
 * android-compat: `android.text.TextPaint`, type only (INSTRUCTION 021, F2): a [Paint] with the extra fields text
 * layout reads. Its values are stored; measuring and drawing text throw `UnsupportedOnDesktop` (see [Paint]).
 */
open class TextPaint : Paint {

    @JvmField var bgColor = 0

    @JvmField var baselineShift = 0

    @JvmField var linkColor = 0

    @JvmField var drawableState: IntArray? = null

    @JvmField var density = 1f

    constructor() : super(0)

    constructor(flags: Int) : super(flags)

    constructor(p: Paint) : super(p)

    fun set(tp: TextPaint) {
        super.set(tp)
        bgColor = tp.bgColor
        baselineShift = tp.baselineShift
        linkColor = tp.linkColor
        drawableState = tp.drawableState
        density = tp.density
    }
}
