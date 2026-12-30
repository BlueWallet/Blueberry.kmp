package io.bluewallet.perseverus

import com.btcmedusa.perseverus.Header
import com.btcmedusa.perseverus.TransportException
import com.btcmedusa.perseverus.TransportRequest
import io.bluewallet.echalote.Abort
import io.bluewallet.echalote.StreamResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test
    fun eight_threads_send_on_distinct_and_shared_tags_and_every_tag_is_closed_once() {
        val closed = Collections.synchronizedList(mutableListOf<String>())
        val ok = StreamResponse(200, "OK", emptyMap(), ByteArray(0))
        val transport =
            EchaloteTransport(
                fetch = { _, _ ->
                    delay(20)
                    ok
                },
                closeIsolation = { closed += it },
            )
        val pool = Executors.newFixedThreadPool(8)
        try {
            val start = CyclicBarrier(8)
            val sent =
                (0 until 8).map { i ->
                    pool.submit<Int> {
                        start.await()
                        repeat(3) { transport.send(request("t$i")) }
                        transport.send(request("shared")).status.toInt()
                    }
                }
            sent.forEach { assertEquals(200, it.get(30, TimeUnit.SECONDS)) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(emptyList(), closed.toList())
        transport.close()
        assertEquals((0 until 8).map { "t$it" }.toSet() + "shared", closed.toSet())
        assertEquals(9, closed.size)
    }

    @Test
    fun close_waits_for_in_flight_send_and_does_not_corrupt_reused_tag() {
        var now = 0L
        val closed = Collections.synchronizedList(mutableListOf<String>())
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CountDownLatch(1)
        val releaseSecond = CompletableDeferred<Unit>()
        val calls = AtomicInteger(0)
        val ok = StreamResponse(200, "OK", emptyMap(), ByteArray(0))
        val transport =
            EchaloteTransport(
                idleCloseMs = 10,
                nowMs = { now },
                fetch = { req, _ ->
                    if (req.circuit == "a") {
                        when (calls.incrementAndGet()) {
                            1 -> {
                                firstEntered.countDown()
                                releaseFirst.await()
                            }
                            2 -> {
                                secondEntered.countDown()
                                releaseSecond.await()
                            }
                        }
                    }
                    ok
                },
                closeIsolation = { closed += it },
            )
        val pool = Executors.newFixedThreadPool(4)
        try {
            val first = pool.submit<Int> { transport.send(request("a")).status.toInt() }
            assertTrue(firstEntered.await(5, TimeUnit.SECONDS))

            val closer = pool.submit { transport.close() }
            // Give close() a chance to run while first send is still in flight.
            Thread.sleep(50)
            assertFalse(closer.isDone, "close() must wait for in-flight sends")
            assertEquals(emptyList(), closed.toList(), "in-flight tag must not be closed yet")

            val second = pool.submit<Int> { transport.send(request("a")).status.toInt() }
            assertTrue(secondEntered.await(5, TimeUnit.SECONDS))

            // Finish first send while second is still in flight, then advance clock past idleCloseMs.
            releaseFirst.complete(Unit)
            assertEquals(200, first.get(5, TimeUnit.SECONDS))
            now = 100
            // Trigger an idle sweep via another tag; "a" is still in flight and must not be closed.
            transport.send(request("other"))
            assertFalse("a" in closed, "live reused tag must not be idle-closed")

            releaseSecond.complete(Unit)
            assertEquals(200, second.get(5, TimeUnit.SECONDS))
            closer.get(5, TimeUnit.SECONDS)
            assertEquals(1, closed.count { it == "a" }, "tag 'a' must be closed exactly once")
        } finally {
            releaseFirst.complete(Unit)
            releaseSecond.complete(Unit)
            pool.shutdownNow()
        }
    }

    @Test
    fun concurrent_and_repeated_close_closes_each_tag_once() {
        val closed = Collections.synchronizedList(mutableListOf<String>())
        val closeStarted = CountDownLatch(1)
        val releaseClose = CompletableDeferred<Unit>()
        val ok = StreamResponse(200, "OK", emptyMap(), ByteArray(0))
        val transport =
            EchaloteTransport(
                fetch = { _, _ -> ok },
                closeIsolation = { tag ->
                    closeStarted.countDown()
                    releaseClose.await()
                    closed += tag
                },
            )
        transport.send(request("a"))
        val pool = Executors.newFixedThreadPool(2)
        try {
            val c1 = pool.submit { transport.close() }
            assertTrue(closeStarted.await(5, TimeUnit.SECONDS))
            val c2 = pool.submit { transport.close() }
            Thread.sleep(50)
            assertFalse(c2.isDone, "concurrent close() must wait for active close to finish")
            releaseClose.complete(Unit)
            c1.get(5, TimeUnit.SECONDS)
            c2.get(5, TimeUnit.SECONDS)
            transport.close()
            assertEquals(listOf("a"), closed.toList())
        } finally {
            releaseClose.complete(Unit)
            pool.shutdownNow()
        }
    }
}
