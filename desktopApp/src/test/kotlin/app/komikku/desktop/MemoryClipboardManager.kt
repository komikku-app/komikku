package app.komikku.desktop

import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.text.AnnotatedString

/**
 * A clipboard that lives in the test (ANSWER 024): a UI test that checks what the app copies provides it as
 * `LocalClipboardManager`, so the text never leaves the test, not even into Compose's headless fallback clipboard, which
 * is shared by every test of the JVM.
 */
class MemoryClipboardManager : ClipboardManager {
    @Volatile
    private var copied: AnnotatedString? = null

    override fun setText(annotatedString: AnnotatedString) {
        copied = annotatedString
    }

    override fun getText(): AnnotatedString? = copied
}
