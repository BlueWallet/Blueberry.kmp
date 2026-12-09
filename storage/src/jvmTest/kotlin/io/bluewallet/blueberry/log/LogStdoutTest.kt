package io.bluewallet.blueberry.log

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertTrue

class LogStdoutTest {
    @Test
    fun log_prints_to_stdout_with_the_default_writer() {
        val previous = System.out
        val captured = ByteArrayOutputStream()
        System.setOut(PrintStream(captured, true, Charsets.UTF_8))
        try {
            log("wallet", "ready")
            val text = captured.toString(Charsets.UTF_8)
            assertTrue(text.contains("blueberry[wallet] ready"), text)
        } finally {
            System.setOut(previous)
        }
    }
}
