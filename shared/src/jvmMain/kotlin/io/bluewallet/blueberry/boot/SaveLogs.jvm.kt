package io.bluewallet.blueberry.boot

import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal actual fun appendLogBytes(
    path: String,
    bytes: ByteArray,
) {
    val file = File(path)
    file.parentFile?.mkdirs()
    FileOutputStream(file, true).use { out ->
        out.write(bytes)
        out.flush()
        out.fd.sync()
    }
}

internal actual fun replaceLogBytes(
    path: String,
    bytes: ByteArray,
) {
    val target = File(path)
    val dir = target.parentFile ?: File(".")
    dir.mkdirs()
    val temp = File.createTempFile(target.name + ".", ".tmp", dir)
    try {
        FileOutputStream(temp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        temp.delete()
    }
}

private var crashHookInstalled = false

internal actual fun installCrashLogHook(record: (Throwable) -> Unit) {
    if (crashHookInstalled) return
    crashHookInstalled = true
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, err ->
        try {
            record(err)
        } catch (_: Throwable) {
            // The original crash must still be delivered.
        }
        previous?.uncaughtException(thread, err)
    }
}

internal actual fun currentThreadName(): String = Thread.currentThread().name ?: "main"

actual fun shareLogFile(path: String) {
    val file = File(path)
    if (!file.isFile) return
    try {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(file)
        }
    } catch (_: Throwable) {
        // No share sheet on this desktop. The file is still on disk.
    }
}
