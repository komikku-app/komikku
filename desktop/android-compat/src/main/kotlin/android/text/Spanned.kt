package android.text

/** android-compat: `android.text.Spanned`. Desktop text carries no spans (plain text only); the flags are Android's. */
interface Spanned : CharSequence {
    companion object {
        const val SPAN_INCLUSIVE_EXCLUSIVE = 17
        const val SPAN_INCLUSIVE_INCLUSIVE = 18
        const val SPAN_EXCLUSIVE_EXCLUSIVE = 33
        const val SPAN_EXCLUSIVE_INCLUSIVE = 34
    }
}
