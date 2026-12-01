package app.komikku.desktop

import app.komikku.desktop.compat.DesktopLog
import exh.log.xLogE
import exh.log.xLogW
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * The tag of an `xLog*` line is the logging class's name (`exh.log.Logging`); a line logged from a companion object is
 * tagged with the class it belongs to, not `Companion` (INSTRUCTION 021, MAC_ON_DEVICE_PASS.md run 2).
 */
class LogTagTest {

    private class Logged {
        fun log() = xLogW("from the class")

        companion object {
            fun log() = xLogW("from its companion")

            fun logError() = xLogE("failure in its companion", IllegalStateException("test"))
        }
    }

    private fun tagsOf(block: () -> Unit): List<Pair<String, String>> {
        val lines = mutableListOf<Pair<String, String>>()
        val previous = DesktopLog.sink
        DesktopLog.sink = { _, tag, message -> synchronized(lines) { lines += tag to message } }
        try {
            block()
        } finally {
            DesktopLog.sink = previous
        }
        return synchronized(lines) { lines.toList() }
    }

    @Test
    fun `a line logged from a companion object is tagged with its class`() {
        val lines = tagsOf {
            Logged().log()
            Logged.log()
            Logged.logError()
        }
        lines.single { "from the class" in it.second }.first shouldBe "Logged"
        lines.single { "from its companion" in it.second }.first shouldBe "Logged"
        lines.first { "failure in its companion" in it.second }.first shouldBe "Logged"
    }
}
