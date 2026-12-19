package io.bluewallet.perseverus

import com.btcmedusa.perseverus.Header
import com.btcmedusa.perseverus.PerseverusTransport
import com.btcmedusa.perseverus.TransportException
import com.btcmedusa.perseverus.TransportRequest
import com.btcmedusa.perseverus.TransportResponse
import io.bluewallet.echalote.Abort
import io.bluewallet.echalote.Echalote
import io.bluewallet.echalote.StreamResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * Sends the Perseverus SDK's requests over echalote, one Tor circuit per SDK circuit tag.
 *
 * Every HTTP status comes back as a response; [TransportException.Failed] means no response.
 * A tag's Tor connection is closed once it has had nothing in flight for [idleCloseMs], and
 * [close] closes the rest.
 */
class EchaloteTransport(
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val idleCloseMs: Long = IDLE_CLOSE_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (TransportRequest, Abort) -> StreamResponse = ::echaloteFetch,
    private val closeIsolation: suspend (String) -> Unit = { Echalote.closeIsolation(it) },
) : PerseverusTransport,
    AutoCloseable {
    private class Tag(
        var inFlight: Int = 0,
        var lastDoneMs: Long = 0,
    )

    private val lock = Mutex()
    private val tags = HashMap<String, Tag>()
    private val closing = HashMap<String, CompletableDeferred<Unit>>()

    // The SDK calls send on its own blocking threads, so runBlocking is the bridge.
    override fun send(request: TransportRequest): TransportResponse =
        runBlocking {
            begin(request.circuit)
            try {
                exchange(request)
            } finally {
                end(request.circuit)
            }
        }

    /** Closes every tag's Tor connection. Call it after the SDK call has returned. */
    override fun close() = runBlocking { closeTags { true } }

    // Anything echalote throws means there is no response. Only a reason string crosses into the SDK.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun exchange(request: TransportRequest): TransportResponse {
        val timeout = request.timeoutMs.toLong().takeIf { it > 0 } ?: defaultTimeoutMs
        val abort = Abort()
        val res =
            try {
                coroutineScope {
                    val timer =
                        launch {
                            delay(timeout)
                            abort.abort()
                        }
                    try {
                        withTimeout(timeout) { fetch(request, abort) }
                    } finally {
                        timer.cancel()
                    }
                }
            } catch (_: TimeoutCancellationException) {
                throw TransportException.Failed("timed out after $timeout ms")
            } catch (error: Exception) {
                throw TransportException.Failed(if (abort.aborted) "timed out after $timeout ms" else error.message ?: error.toString())
            }
        return TransportResponse(res.status.toUShort(), responseHeaders(res.headers), res.body)
    }

    /** Counts the request in, first waiting out a close of the same tag that is under way. */
    private suspend fun begin(tag: String) {
        while (true) {
            val pending =
                lock.withLock {
                    closing[tag].also { if (it == null) tags.getOrPut(tag, ::Tag).inFlight++ }
                } ?: return
            pending.await()
        }
    }

    private suspend fun end(tag: String) {
        val now = nowMs()
        lock.withLock {
            tags[tag]?.let {
                it.inFlight--
                it.lastDoneMs = now
            }
        }
        closeTags { it.inFlight == 0 && now - it.lastDoneMs > idleCloseMs }
    }

    private suspend fun closeTags(which: (Tag) -> Boolean) {
        val picked =
            lock.withLock {
                tags.filterValues(which).keys.associateWith { CompletableDeferred<Unit>() }.onEach { (tag, done) ->
                    tags.remove(tag)
                    closing[tag] = done
                }
            }
        for ((tag, done) in picked) {
            try {
                runCatching { closeIsolation(tag) }
            } finally {
                lock.withLock { closing.remove(tag) }
                done.complete(Unit)
            }
        }
    }
}

internal suspend fun echaloteFetch(
    request: TransportRequest,
    abort: Abort,
): StreamResponse =
    Echalote.fetch(
        request.url,
        abort,
        request.method,
        requestHeaders(request.headers),
        request.body,
        isolation = request.circuit,
    )

internal fun requestHeaders(headers: List<Header>): Map<String, String> = headers.associate { it.name to it.value }

// echalote decodes chunked and gzip/deflate bodies but keeps these headers as they arrived.
private val FRAMING_HEADERS = listOf("Content-Length", "Content-Encoding", "Transfer-Encoding")

internal fun responseHeaders(headers: Map<String, String>): List<Header> =
    headers
        .filterKeys { name -> FRAMING_HEADERS.none { it.equals(name, ignoreCase = true) } }
        .map { Header(it.key, it.value) }

private const val DEFAULT_TIMEOUT_MS = 120_000L
private const val IDLE_CLOSE_MS = 60_000L
