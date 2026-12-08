@file:Suppress("TooGenericExceptionCaught")

package io.bluewallet.blueberry.log

import kotlin.concurrent.Volatile

internal var logWriter: (String) -> Unit = ::println

@Volatile
private var logFileAppend: ((String) -> Unit)? = null

/** While set, each printed line is also handed to the support-file sink. */
fun setLogFileAppend(append: ((String) -> Unit)?) {
    logFileAppend = append
}

fun log(
    scope: String,
    message: String,
) {
    emit("blueberry[$scope] $message")
}

fun logError(
    scope: String,
    message: String,
    err: Throwable? = null,
) {
    val line =
        if (err == null) {
            "blueberry[$scope] ERROR $message"
        } else {
            "blueberry[$scope] ERROR $message: ${safeDetail(err)}"
        }
    emit(line)
    err?.let { throwable ->
        try {
            throwable.printStackTrace()
        } catch (_: Throwable) {
            // A broken stack dump must not take down the caller.
        }
    }
}

private fun emit(line: String) {
    try {
        logWriter(line)
    } catch (_: Throwable) {
        // Logging must not take down the caller.
    }
    try {
        logFileAppend?.invoke(line)
    } catch (_: Throwable) {
        // A broken file sink must not take down the caller.
    }
}

internal fun safeDetail(err: Throwable): String {
    val message =
        try {
            err.message
        } catch (_: Throwable) {
            return className(err)
        }
    return message ?: try {
        err.toString()
    } catch (_: Throwable) {
        className(err)
    }
}

private fun className(err: Throwable): String = err::class.simpleName ?: err::class.qualifiedName ?: "Throwable"
