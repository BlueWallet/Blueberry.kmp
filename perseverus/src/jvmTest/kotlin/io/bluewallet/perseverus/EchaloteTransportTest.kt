package io.bluewallet.perseverus

import com.btcmedusa.perseverus.Header
import com.btcmedusa.perseverus.TransportException
import com.btcmedusa.perseverus.TransportRequest
import io.bluewallet.echalote.Abort
import io.bluewallet.echalote.StreamResponse
import kotlinx.coroutines.awaitCancellation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EchaloteTransportTest {
    private fun request(
        circuit: String = "q",
        timeoutMs: ULong = 0u,
    ) = TransportRequest(
        "GET",
        "https://api.btcmedusa.com/v1/meta",
        listOf(Header("Accept", "application/json")),
        ByteArray(0),
        circuit,
        timeoutMs,
    )

    @Test
    fun returns_any_status_with_body_and_drops_framing_headers() {
        val headers =
            mapOf("content-length" to "7", "Content-Encoding" to "gzip", "Transfer-Encoding" to "chunked", "X-Id" to "1")
        val transport =
            EchaloteTransport(
                fetch = { _, _ -> StreamResponse(403, "Forbidden", headers, "{\"e\":1}".encodeToByteArray()) },
                closeIsolation = {},
            )
        val res = transport.send(request())
        assertEquals(403.toUShort(), res.status)
        assertEquals(listOf(Header("X-Id", "1")), res.headers)
        assertEquals("{\"e\":1}", res.body.decodeToString())
    }

    @Test
    fun passes_request_headers_as_a_map() {
        assertEquals(
            mapOf("A" to "2", "B" to "3"),
            requestHeaders(listOf(Header("A", "1"), Header("B", "3"), Header("A", "2"))),
        )
    }

    @Test
    fun no_response_is_a_transport_failure() {
        val transport = EchaloteTransport(fetch = { _, _ -> error("circuit failed") }, closeIsolation = {})
        assertEquals("circuit failed", assertFailsWith<TransportException.Failed> { transport.send(request()) }.reason)
    }

    @Test
    fun times_out_with_the_request_timeout_or_the_default() {
        val hang: suspend (TransportRequest, Abort) -> StreamResponse = { _, _ -> awaitCancellation() }
        val transport = EchaloteTransport(defaultTimeoutMs = 50, fetch = hang, closeIsolation = {})
        assertEquals(
            "timed out after 30 ms",
            assertFailsWith<TransportException.Failed> { transport.send(request(timeoutMs = 30u)) }.reason,
        )
        assertEquals("timed out after 50 ms", assertFailsWith<TransportException.Failed> { transport.send(request()) }.reason)
    }

    @Test
    fun closes_tags_idle_longer_than_the_limit_and_the_rest_on_close() {
        var now = 0L
        val closed = mutableListOf<String>()
        val ok = StreamResponse(200, "OK", emptyMap(), ByteArray(0))
        val transport =
            EchaloteTransport(idleCloseMs = 60_000, nowMs = { now }, fetch = { _, _ -> ok }, closeIsolation = { closed += it })
        transport.send(request("a"))
        transport.send(request("b"))
        now = 60_000
        transport.send(request("b"))
        assertEquals(emptyList(), closed)
        now = 60_001
        transport.send(request("c"))
        assertEquals(listOf("a"), closed)
        transport.close()
        assertEquals(setOf("a", "b", "c"), closed.toSet())
    }
}
