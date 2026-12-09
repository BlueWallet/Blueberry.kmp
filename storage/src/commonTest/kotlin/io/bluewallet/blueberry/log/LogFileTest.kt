package io.bluewallet.blueberry.log

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class LogFileTest {
    @Test
    fun append_keeps_the_line_and_a_newline() {
        val file = MemoryLogFile()
        file.append("blueberry[peers-discovery] start")
        assertEquals("blueberry[peers-discovery] start\n", file.text())
    }

    @Test
    fun append_drops_the_oldest_lines_once_the_cap_is_passed() {
        val file = MemoryLogFile(cap = 40)
        file.append("old-line-that-should-go")
        file.append("new-line-that-stays")
        val text = file.text()
        assertFalse(text.contains("old-line-that-should-go"), text)
        assertTrue(text.contains("new-line-that-stays"), text)
        assertTrue(text.endsWith("\n"), text)
        assertTrue(text.encodeToByteArray().size <= 40, text)
    }

    @Test
    fun append_does_not_throw_when_the_file_write_fails() {
        val file =
            LogFileSink(
                size = { 0L },
                appendBytes = { throw IllegalStateException("disk") },
                read = { ByteArray(0) },
                write = { throw IllegalStateException("disk") },
            )
        file.append("blueberry[crash] boom")
    }

    @Test
    fun crash_text_includes_the_exception_message() {
        val text = crashLogText(IllegalStateException("wallet closed"), threadName = "main")
        assertTrue(text.startsWith("blueberry[crash]"), text)
        assertTrue(text.contains("wallet closed"), text)
        assertTrue(text.contains("main"), text)
    }

    @Test
    fun log_also_appends_the_printed_line_when_a_file_sink_is_set() {
        val lines = mutableListOf<String>()
        val previous = logWriter
        logWriter = { }
        setLogFileAppend { lines += it }
        try {
            log("peers-discovery", "start")
            assertEquals(listOf("blueberry[peers-discovery] start"), lines)
        } finally {
            setLogFileAppend(null)
            logWriter = previous
        }
    }

    @Test
    fun log_still_prints_when_the_file_sink_throws() {
        val previous = logWriter
        val printed = mutableListOf<String>()
        logWriter = { printed += it }
        setLogFileAppend { fail("sink should be caught") }
        try {
            log("wallet", "ready")
            assertEquals(listOf("blueberry[wallet] ready"), printed)
        } finally {
            setLogFileAppend(null)
            logWriter = previous
        }
    }

    @Test
    fun full_file_compacts_once_then_appends() {
        val file = MemoryLogFile(cap = 80)
        repeat(8) { file.append("0123456789abcdef") }
        assertTrue(file.writes in 1..2, "writes=${file.writes} appends=${file.appends}")
        assertTrue(file.writes < file.appends, "writes=${file.writes} appends=${file.appends}")
        assertTrue(file.text().encodeToByteArray().size <= 80, file.text())
        assertTrue(file.text().contains("0123456789abcdef"), file.text())
    }

    @Test
    fun close_drops_later_lines() {
        val file = MemoryLogFile()
        file.append("one")
        file.close()
        file.append("two")
        assertEquals("one\n", file.text())
    }
}

private class MemoryLogFile(
    cap: Int = LOG_FILE_CAP_BYTES,
) {
    private var bytes = ByteArray(0)
    var writes: Int = 0
        private set
    var appends: Int = 0
        private set

    private val sink =
        LogFileSink(
            size = { bytes.size.toLong() },
            appendBytes = { extra ->
                bytes += extra
                appends += 1
            },
            read = { bytes },
            write = { next ->
                bytes = next
                writes += 1
            },
            cap = cap,
        )

    fun append(line: String) = sink.append(line)

    fun close() = sink.close()

    fun text(): String = bytes.decodeToString()
}
