package io.bluewallet.blueberry.boot

import io.bluewallet.blueberry.log.LogFileSink
import io.bluewallet.blueberry.log.crashLogText
import io.bluewallet.blueberry.log.log
import io.bluewallet.blueberry.log.setLogFileAppend
import io.bluewallet.blueberry.storage.Database
import kotlin.concurrent.Volatile

const val SAVE_LOGS_KEY = "save_logs"

fun loadSaveLogs(db: Database): Boolean = db.keyValue.get(SAVE_LOGS_KEY) == "1"

fun saveSaveLogs(
    db: Database,
    on: Boolean,
) {
    db.keyValue.set(SAVE_LOGS_KEY, if (on) "1" else "0")
}

fun blueberryLogPath(databasePath: String): String? {
    if (isInMemorySqlitePath(databasePath)) return null
    val slash = databasePath.lastIndexOf('/')
    val dir = if (slash < 0) "." else databasePath.substring(0, slash)
    return "$dir/blueberry.log"
}

@Volatile
private var activeSink: LogFileSink? = null

/**
 * Turns the support file on or off. The crash hook stays installed and writes only while the
 * sink is on, so a crash after the switch is flipped on is in the file.
 */
fun applySaveLogs(
    databasePath: String,
    enabled: Boolean,
    announce: Boolean = false,
) {
    installCrashLogHook { err ->
        activeSink?.append(crashLogText(err, currentThreadName()))
    }
    val path = blueberryLogPath(databasePath) ?: return
    if (!enabled) {
        val sink = activeSink
        activeSink = null
        setLogFileAppend(null)
        sink?.close()
        try {
            deleteFileIfExists(path)
        } catch (_: Throwable) {
            // A stuck log file must not block the switch or a wallet wipe.
        }
        return
    }
    val previous = activeSink
    setLogFileAppend(null)
    previous?.close()
    val sink = logFileSink(path)
    activeSink = sink
    setLogFileAppend { line -> activeSink?.append(line) }
    if (announce) log("logs", "saving started")
}

fun shareSaveLogs(databasePath: String) {
    val path = blueberryLogPath(databasePath) ?: return
    shareLogFile(path)
}

private fun logFileSink(path: String): LogFileSink =
    LogFileSink(
        size = { existingFileBytes(path) },
        appendBytes = { appendLogBytes(path, it) },
        read = { readFileBytesOrNull(path) ?: ByteArray(0) },
        write = { replaceLogBytes(path, it) },
    )

internal expect fun currentThreadName(): String

expect fun shareLogFile(path: String)
