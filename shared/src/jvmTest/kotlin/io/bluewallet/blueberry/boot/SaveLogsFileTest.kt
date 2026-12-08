package io.bluewallet.blueberry.boot

import io.bluewallet.blueberry.log.log
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SaveLogsFileTest {
    @Test
    fun on_appends_a_flushed_line_and_off_deletes_the_file() {
        val dir = Files.createTempDirectory("save-logs")
        val databasePath = dir.resolve("blueberry.sqlite").toString()
        val logFile = File(checkNotNull(blueberryLogPath(databasePath)))
        try {
            applySaveLogs(databasePath, enabled = true, announce = true)
            log("wallet", "ready")
            val text = logFile.readText()
            assertTrue(text.contains("blueberry[logs] saving started"), text)
            assertTrue(text.contains("blueberry[wallet] ready"), text)
            applySaveLogs(databasePath, enabled = false)
            assertFalse(logFile.exists())
        } finally {
            applySaveLogs(databasePath, enabled = false)
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun crash_hook_writes_the_exception_into_the_file() {
        val dir = Files.createTempDirectory("save-logs-crash")
        val databasePath = dir.resolve("blueberry.sqlite").toString()
        val logFile = File(checkNotNull(blueberryLogPath(databasePath)))
        try {
            applySaveLogs(databasePath, enabled = true)
            val handler = checkNotNull(Thread.getDefaultUncaughtExceptionHandler())
            handler.uncaughtException(Thread.currentThread(), IllegalStateException("wallet closed"))
            val text = logFile.readText()
            assertTrue(text.contains("blueberry[crash]"), text)
            assertTrue(text.contains("wallet closed"), text)
        } finally {
            applySaveLogs(databasePath, enabled = false)
            dir.toFile().deleteRecursively()
        }
    }
}
