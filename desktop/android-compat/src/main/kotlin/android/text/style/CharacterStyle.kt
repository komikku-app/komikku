package android.text.style

import android.text.TextPaint

/**
 * android-compat: `android.text.style.CharacterStyle`, type only (INSTRUCTION 021, F2): the base of the spans
 * extensions define. Desktop text carries no spans (`SpannableString.setSpan` drops them), so it is never applied.
 */
abstract class CharacterStyle {
    abstract fun updateDrawState(tp: TextPaint)

    open fun getUnderlying(): CharacterStyle = this
}
