package io.bluewallet.blueberry.boot

import io.bluewallet.blueberry.log.log
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun off_does_not_throw_when_the_log_path_cannot_be_deleted() {
        val dir = Files.createTempDirectory("save-logs-stuck")
        val databasePath = dir.resolve("blueberry.sqlite").toString()
        val logPath = File(checkNotNull(blueberryLogPath(databasePath)))
        logPath.mkdirs()
        File(logPath, "stuck").writeText("x")
        try {
            applySaveLogs(databasePath, enabled = false)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun turning_on_again_keeps_one_writer() {
        val dir = Files.createTempDirectory("save-logs-again")
        val databasePath = dir.resolve("blueberry.sqlite").toString()
        val logFile = File(checkNotNull(blueberryLogPath(databasePath)))
        try {
            applySaveLogs(databasePath, enabled = true)
            applySaveLogs(databasePath, enabled = true)
            log("wallet", "ready")
            val text = logFile.readText()
            assertEquals(1, text.lines().count { it.contains("blueberry[wallet] ready") })
        } finally {
            applySaveLogs(databasePath, enabled = false)
            dir.toFile().deleteRecursively()
        }
    }
}
