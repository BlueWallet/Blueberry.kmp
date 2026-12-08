package io.bluewallet.blueberry.log

internal actual class LogFileLock {
    actual fun <T> withLock(block: () -> T): T = synchronized(this) { block() }
}
