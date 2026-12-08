package io.bluewallet.blueberry.boot

internal expect fun appendLogBytes(
    path: String,
    bytes: ByteArray,
)

/** Replaces the log file. Must not change backup flags on the parent directory. */
internal expect fun replaceLogBytes(
    path: String,
    bytes: ByteArray,
)

internal expect fun installCrashLogHook(record: (Throwable) -> Unit)
