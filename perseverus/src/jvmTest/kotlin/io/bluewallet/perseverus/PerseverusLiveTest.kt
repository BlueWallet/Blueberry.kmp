package io.bluewallet.perseverus

import com.btcmedusa.perseverus.AnalyzeOptions
import com.btcmedusa.perseverus.Config
import com.btcmedusa.perseverus.InputRef
import com.btcmedusa.perseverus.Perseverus
import com.btcmedusa.perseverus.PerseverusException
import com.btcmedusa.perseverus.Transport
import com.btcmedusa.perseverus.TransportCheck
import com.btcmedusa.perseverus.TransportVerdict
import com.btcmedusa.perseverus.checkTransport
import org.junit.Assume.assumeTrue
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Real Tor, real server, no tokens. Runs only with PERSEVERUS_LIVE=1, plus
 * PERSEVERUS_COIN=txid:vout:height[:sats] (a coin in the server's filters) and PERSEVERUS_TIP.
 */
class PerseverusLiveTest {
    @Test
    fun analysis_over_echalote_reaches_the_token_step() {
        assumeTrue("set PERSEVERUS_LIVE=1 to run against real Tor", System.getenv("PERSEVERUS_LIVE") == "1")
        val coin = requireNotNull(System.getenv("PERSEVERUS_COIN")) { "set PERSEVERUS_COIN=txid:vout:height[:sats]" }.split(":")
        val tip = requireNotNull(System.getenv("PERSEVERUS_TIP")) { "set PERSEVERUS_TIP" }.toUInt()
        val input = InputRef(coin[0], coin[1].toUInt(), coin[2].toUInt(), coin.getOrNull(3)?.toULong())
        val work = Files.createTempDirectory("perseverus-live").toFile()
        val started = System.nanoTime()
        try {
            EchaloteTransport(fetch = ::loggedFetch).use { transport ->
                var check = timed("checkTransport(8), Tor start-up included") { checkTransport(ENDPOINT, transport, 8u) }
                log(describe(check))
                if (check.verdict == TransportVerdict.INCONCLUSIVE) {
                    check = timed("checkTransport(8) retry") { checkTransport(ENDPOINT, transport, 8u) }
                    log(describe(check))
                }
                assertEquals(TransportVerdict.PASS, check.verdict, check.summary)
                val config =
                    Config(
                        endpoint = ENDPOINT,
                        dataDir = work.resolve("data").path,
                        transport = Transport.Custom(transport),
                        expectedServerPubkey = null,
                        provingKeyPath = ensureProvingKey(work.resolve("key").path),
                    )
                timed("connect") { Perseverus.connect(config) }.use { medusa ->
                    log("serverPubkey " + timed("serverPubkey") { medusa.serverPubkey() })
                    log("currentMonth " + timed("currentMonth") { medusa.currentMonth() })
                    assertEquals(0u, timed("tokenBalance") { medusa.tokenBalance() })
                    val result =
                        timed("analyzeInputs") {
                            runCatching { medusa.analyzeInputs(listOf(input), AnalyzeOptions(8u, tip)) }
                        }
                    val error = result.exceptionOrNull()
                    log("analyzeInputs -> " + (error?.let { "${it::class.simpleName}: ${it.message}" } ?: result.getOrNull()))
                    assertTrue(error is PerseverusException.InsufficientTokens, "expected InsufficientTokens")
                }
                timed("close tags") { transport.close() }
            }
        } finally {
            work.deleteRecursively()
            log("total ${(System.nanoTime() - started) / 1_000_000} ms")
        }
    }

    private suspend fun loggedFetch(
        request: com.btcmedusa.perseverus.TransportRequest,
        abort: io.bluewallet.echalote.Abort,
    ): io.bluewallet.echalote.StreamResponse {
        val t0 = System.nanoTime()
        val path = URI(request.url).path
        try {
            return echaloteFetch(request, abort).also {
                val code = if (it.status == 403) " " + it.body.decodeToString().take(120) else ""
                log("request ${request.method} $path circuit=${request.circuit} status=${it.status} ${ms(t0)} ms$code")
            }
        } catch (e: Exception) {
            log("request ${request.method} $path circuit=${request.circuit} failed after ${ms(t0)} ms: ${e.message}")
            throw e
        }
    }

    private fun describe(c: TransportCheck) =
        "verdict=${c.verdict} circuits=${c.circuitsTested} distinctExits=${c.distinctExits} sharedExits=${c.sharedExits} " +
            "refused=${c.refusedRequests} changedExit=${c.circuitsThatChangedExit} summary=${c.summary}"

    private fun <T> timed(
        step: String,
        block: () -> T,
    ): T {
        val t0 = System.nanoTime()
        try {
            return block()
        } finally {
            log("$step ${ms(t0)} ms")
        }
    }

    private fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000

    private fun log(line: String) = println("perseverus-live: $line")

    private companion object {
        const val ENDPOINT = "https://api.btcmedusa.com"
    }
}
