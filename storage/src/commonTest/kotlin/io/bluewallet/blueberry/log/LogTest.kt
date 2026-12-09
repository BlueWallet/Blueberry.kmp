package io.bluewallet.blueberry.log

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogTest {
    @Test
    fun log_prints_every_scope_including_ones_the_old_allowlist_dropped() {
        val lines =
            capture {
                log("peers-discovery", "start")
            }
        assertEquals(listOf("blueberry[peers-discovery] start"), lines)
    }

    @Test
    fun log_prints_an_empty_scope() {
        val lines =
            capture {
                log("", "x")
            }
        assertEquals(listOf("blueberry[] x"), lines)
    }

    @Test
    fun log_error_without_throwable_marks_ERROR() {
        val lines =
            capture {
                logError("chain-headers", "loop fail")
            }
        assertEquals(listOf("blueberry[chain-headers] ERROR loop fail"), lines)
    }

    @Test
    fun log_error_appends_throwable_detail() {
        val lines =
            capture {
                logError("broadcast", "dial fail", IllegalStateException("closed"))
            }
        assertTrue(
            lines.any { it.contains("blueberry[broadcast] ERROR dial fail: closed") },
            lines.toString(),
        )
    }

    @Test
    @Suppress("TooGenericExceptionThrown")
    fun log_does_not_throw_when_the_writer_throws() {
        logWriter = { throw RuntimeException("disk") }
        try {
            log("tor", "dial")
        } finally {
            logWriter = ::println
        }
    }

    @Test
    fun log_error_does_not_throw_when_throwable_message_throws() {
        val err =
            object : Throwable() {
                override val message: String
                    get() = throw MessageGetterFailure()
            }
        val lines =
            capture {
                logError("parse-blocks", "scan", err)
            }
        assertTrue(lines.isNotEmpty(), lines.toString())
        assertTrue(
            lines.first().startsWith("blueberry[parse-blocks] ERROR scan:"),
            lines.toString(),
        )
    }
}

private class MessageGetterFailure : Throwable()

private fun capture(block: () -> Unit): List<String> {
    val lines = mutableListOf<String>()
    logWriter = { lines.add(it) }
    try {
        block()
    } finally {
        logWriter = ::println
    }
    return lines
}
