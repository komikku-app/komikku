package exh.log

import com.elvishew.xlog.LogConfiguration
import com.elvishew.xlog.XLog
import com.elvishew.xlog.printer.Printer
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.Collections
import com.elvishew.xlog.LogLevel as XLogLevel

/**
 * The tag of an `xLog*` line is the logging class's name; a line logged from a companion object is tagged with the
 * class it belongs to, not `Companion`.
 */
class LoggingTagTest {

    private class Logged {
        fun log() = xLogW("from the class")

        companion object {
            fun log() = xLogW("from its companion")

            fun logError() = xLogE("failure in its companion", IllegalStateException("test"))
        }
    }

    private class Named {
        companion object Registry {
            fun log() = xLogW("from a named companion")
        }
    }

    @Test
    fun `a line logged from a companion object is tagged with its class`() {
        lines.clear()
        Logged().log()
        Logged.log()
        Logged.logError()

        tagOf("from the class") shouldBe "Logged"
        tagOf("from its companion") shouldBe "Logged"
        tagOf("failure in its companion") shouldBe "Logged"
    }

    @Test
    fun `a named companion object keeps its own name`() {
        lines.clear()
        Named.log()

        tagOf("from a named companion") shouldBe "Registry"
    }

    private fun tagOf(message: String): String = synchronized(lines) { lines.first { message in it.second }.first }

    companion object {
        private val lines: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())

        @JvmStatic
        @BeforeAll
        fun initXLog() {
            XLog.init(
                LogConfiguration.Builder().logLevel(XLogLevel.ALL).build(),
                Printer { _, tag, message -> lines += tag to message },
            )
        }
    }
}
