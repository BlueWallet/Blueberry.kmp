package io.bluewallet.blueberry.log

import platform.Foundation.NSLock

internal actual class LogFileLock {
    private val lock = NSLock()

    actual fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
