package android.text.style

import android.text.TextPaint

/**
 * android-compat: `android.text.style.MetricAffectingSpan`, type only (INSTRUCTION 021, F2): Keiyoushi's
 * text-interceptor library subclasses it for its fallback font. Never applied on desktop (see [CharacterStyle]).
 */
abstract class MetricAffectingSpan :
    CharacterStyle(),
    UpdateLayout {
    abstract fun updateMeasureState(textPaint: TextPaint)

    override fun getUnderlying(): MetricAffectingSpan = this
}
