@file:Suppress("TooGenericExceptionCaught")

package io.bluewallet.blueberry.log

internal var logWriter: (String) -> Unit = ::println

fun log(
    scope: String,
    message: String,
) {
    try {
        logWriter("blueberry[$scope] $message")
    } catch (_: Throwable) {
    }
}

fun logError(
    scope: String,
    message: String,
    err: Throwable? = null,
) {
    try {
        if (err == null) {
            logWriter("blueberry[$scope] ERROR $message")
        } else {
            logWriter("blueberry[$scope] ERROR $message: ${safeDetail(err)}")
            try {
                err.printStackTrace()
            } catch (_: Throwable) {
            }
        }
    } catch (_: Throwable) {
    }
}

private fun safeDetail(err: Throwable): String {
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
