package io.bluewallet.blueberry.log

internal expect class LogFileLock() {
    fun <T> withLock(block: () -> T): T
}
