package io.bluewallet.blueberry.boot

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSError
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.writeData
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ReportUnhandledExceptionHook
import kotlin.native.setUnhandledExceptionHook
import kotlin.native.terminateWithUnhandledException

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun appendLogBytes(
    path: String,
    bytes: ByteArray,
) {
    val fm = NSFileManager.defaultManager
    if (!fm.fileExistsAtPath(path)) {
        fm.createFileAtPath(path, contents = null, attributes = null)
    }
    val handle = NSFileHandle.fileHandleForWritingAtPath(path) ?: return
    memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        val offset = alloc<ULongVar>()
        try {
            handle.seekToEndReturningOffset(offset.ptr, err.ptr)
            if (err.value != null) error("log seek failed: ${err.value?.localizedDescription}")
            if (bytes.isNotEmpty()) {
                bytes.usePinned { pinned ->
                    val data =
                        NSData.create(
                            bytes = pinned.addressOf(0),
                            length = bytes.size.toULong(),
                        )
                    if (!handle.writeData(data, err.ptr)) {
                        error("log write failed: ${err.value?.localizedDescription}")
                    }
                }
            }
            if (!handle.synchronizeAndReturnError(err.ptr)) {
                error("log sync failed: ${err.value?.localizedDescription}")
            }
        } finally {
            handle.closeAndReturnError(err.ptr)
        }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun replaceLogBytes(
    path: String,
    bytes: ByteArray,
) {
    val data =
        bytes.usePinned { pinned ->
            NSData.create(
                bytes = if (bytes.isEmpty()) null else pinned.addressOf(0),
                length = bytes.size.toULong(),
            )
        }
    // Atomic replace of the log only. Do not mark the parent folder excluded from backup.
    val ok = data.writeToFile(path, options = NSDataWritingAtomic, error = null)
    if (!ok) error("log replace failed: $path")
}

private var crashHookInstalled = false

@OptIn(ExperimentalNativeApi::class)
internal actual fun installCrashLogHook(record: (Throwable) -> Unit) {
    if (crashHookInstalled) return
    crashHookInstalled = true
    var previous: ReportUnhandledExceptionHook? = null
    previous =
        setUnhandledExceptionHook { err ->
            try {
                record(err)
            } catch (_: Throwable) {
                // Keep going so the process still terminates.
            }
            previous?.invoke(err)
            terminateWithUnhandledException(err)
        }
}

internal actual fun currentThreadName(): String = "main"

private var shareHost: UIViewController? = null

fun installLogShareHost(host: UIViewController) {
    shareHost = host
}

@OptIn(ExperimentalForeignApi::class)
actual fun shareLogFile(path: String) {
    val host = shareHost ?: return
    if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return
    val url = NSURL.fileURLWithPath(path)
    val activity = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
    activity.popoverPresentationController?.let { pop ->
        pop.sourceView = host.view
        pop.sourceRect = CGRectMake(0.0, 0.0, 1.0, 1.0)
    }
    topmost(host).presentViewController(activity, animated = true, completion = null)
}

private fun topmost(root: UIViewController): UIViewController {
    var top = root
    while (true) {
        val next = top.presentedViewController ?: return top
        if (next.isBeingDismissed()) return top
        top = next
    }
}
