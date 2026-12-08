package io.bluewallet.blueberry.log

import kotlin.concurrent.Volatile

/** Support file cap. Oldest lines are dropped so the file stays about 1 MB. */
const val LOG_FILE_CAP_BYTES = 1_048_576

/** How much of the oldest log to drop when the file is full. Not every line. */
const val LOG_FILE_DROP_BYTES = 128 * 1024

/**
 * Appends log lines to a caller-supplied file. Each append is flushed by the
 * write callbacks. A failed write is swallowed so logging never crashes the app.
 */
class LogFileSink(
    private val size: () -> Long,
    private val appendBytes: (ByteArray) -> Unit,
    private val read: () -> ByteArray,
    private val write: (ByteArray) -> Unit,
    private val cap: Int = LOG_FILE_CAP_BYTES,
) {
    private val lock = LogFileLock()

    @Volatile
    private var closed = false

    /** Further appends do nothing. Call this before deleting the file. */
    fun close() {
        lock.withLock { closed = true }
    }

    fun append(line: String) {
        try {
            val extra = (line + "\n").encodeToByteArray()
            lock.withLock {
                if (!closed) {
                    val current = size()
                    if (current >= 0L && current + extra.size <= cap) {
                        appendBytes(extra)
                    } else {
                        compactThenAppend(extra)
                    }
                }
            }
        } catch (_: Throwable) {
            // A full disk must not take down sync.
        }
    }

    private fun compactThenAppend(extra: ByteArray) {
        val bytes = read()
        val kept = bytes.copyOfRange(chunkDropEnd(bytes, LOG_FILE_DROP_BYTES), bytes.size)
        if (kept.size + extra.size <= cap) {
            write(kept)
            appendBytes(extra)
        } else {
            write(cappedLogBytes(kept, extra, cap))
        }
    }
}

internal fun cappedLogBytes(
    current: ByteArray,
    extra: ByteArray,
    cap: Int,
): ByteArray =
    when {
        cap <= 0 -> ByteArray(0)
        extra.size >= cap -> extra.copyOfRange(extra.size - cap, extra.size)
        else -> dropOldest(current + extra, extra.size, cap)
    }

private fun dropOldest(
    combined: ByteArray,
    extraSize: Int,
    cap: Int,
): ByteArray {
    if (combined.size <= cap) return combined
    var start = combined.size - cap
    if (start > 0 && combined[start - 1].toInt() != '\n'.code) {
        val newline = indexOfByte(combined, '\n'.code.toByte(), start)
        val snapped = if (newline >= 0) newline + 1 else start
        if (snapped < combined.size && combined.size - snapped >= extraSize) {
            start = snapped
        }
    }
    return combined.copyOfRange(start, combined.size)
}

internal fun chunkDropEnd(
    bytes: ByteArray,
    dropBytes: Int,
): Int {
    if (bytes.isEmpty() || dropBytes <= 0) return 0
    var end = minOf(dropBytes, bytes.size)
    if (end < bytes.size && end > 0 && bytes[end - 1].toInt() != '\n'.code) {
        val newline = indexOfByte(bytes, '\n'.code.toByte(), end)
        if (newline >= 0) end = newline + 1
    }
    return end
}

private fun indexOfByte(
    bytes: ByteArray,
    element: Byte,
    from: Int,
): Int {
    var index = from
    while (index < bytes.size) {
        if (bytes[index] == element) return index
        index += 1
    }
    return -1
}

fun crashLogText(
    err: Throwable,
    threadName: String,
): String {
    val detail = safeDetail(err)
    val head = "blueberry[crash] thread=$threadName $detail"
    val stack =
        try {
            err.stackTraceToString()
        } catch (_: Throwable) {
            ""
        }
    return if (stack.isBlank() || stack == detail) head else "$head\n$stack"
}
