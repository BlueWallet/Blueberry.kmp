package io.bluewallet.blueberry

import com.btcmedusa.perseverus.PerseverusException
import com.btcmedusa.perseverus.PerseverusTransport
import com.btcmedusa.perseverus.TransportException
import com.btcmedusa.perseverus.TransportRequest
import com.btcmedusa.perseverus.TransportResponse
import com.btcmedusa.perseverus.TransportVerdict
import com.btcmedusa.perseverus.checkTransport
import com.btcmedusa.perseverus.minDecoysPerInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PerseverusIosSpikeTest {
    @Test
    fun calls_the_linked_rust_sdk() {
        val n = minDecoysPerInput()
        println("SPIKE minDecoysPerInput=$n")
        assertEquals(4u, n)
        checkPerseverus()
    }

    // Rust calls back into this Kotlin object: the Transport.Custom path.
    private class FakeTor : PerseverusTransport {
        val circuits = mutableListOf<String>()

        override fun send(request: TransportRequest): TransportResponse {
            circuits += request.circuit
            val exit = "10.0.0.${circuits.distinct().indexOf(request.circuit)}"
            return TransportResponse(200.toUShort(), emptyList(), "{\"exit_ip\":\"$exit\"}".encodeToByteArray())
        }
    }

    @Test
    fun rust_calls_a_kotlin_transport_and_reads_its_answers() {
        val transport = FakeTor()
        val check = checkTransport("https://example.invalid", transport, 4u)
        println("SPIKE checkTransport verdict=${check.verdict} requests=${transport.circuits.size} distinctExits=${check.distinctExits}")
        assertEquals(TransportVerdict.PASS, check.verdict)
        assertEquals(8, transport.circuits.size)
        assertEquals(4, transport.circuits.distinct().size)
        assertEquals(4u, check.distinctExits)
    }

    @Test
    fun a_kotlin_exception_in_the_transport_comes_back_as_a_network_error() {
        val failing =
            object : PerseverusTransport {
                override fun send(request: TransportRequest): TransportResponse = throw TransportException.Failed("tor down")
            }
        val e = assertFailsWith<PerseverusException.Network> { checkTransport("https://example.invalid", failing, 4u) }
        println("SPIKE transport failure surfaced: ${e.message}")
        assertTrue(e.message.orEmpty().contains("tor down"))
    }
}
