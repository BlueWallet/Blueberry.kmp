package io.bluewallet.blueberry.boot

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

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
        if (!temp.renameTo(target)) throw IOException("rename failed: $temp -> $target")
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

private var shareActivity: Activity? = null

fun installLogShareActivity(activity: Activity) {
    shareActivity = activity
}

fun clearLogShareActivity(activity: Activity) {
    if (shareActivity == activity) shareActivity = null
}

actual fun shareLogFile(path: String) {
    val activity = shareActivity ?: return
    val file = File(path)
    if (!file.isFile) return
    try {
        val uri =
            FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                file,
            )
        val send =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("blueberry.log", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        activity.startActivity(Intent.createChooser(send, "Share logs"))
    } catch (_: Throwable) {
        // A missing share target must not crash Settings.
    }
}
