package io.bluewallet.blueberry

import com.btcmedusa.perseverus.AnalysisResult
import com.btcmedusa.perseverus.AnalyzeOptions
import com.btcmedusa.perseverus.Finding
import com.btcmedusa.perseverus.InputRef
import com.btcmedusa.perseverus.PayMethod
import com.btcmedusa.perseverus.PerseverusException
import com.btcmedusa.perseverus.Plan
import com.btcmedusa.perseverus.PrivacyReport
import com.btcmedusa.perseverus.Purchase
import com.btcmedusa.perseverus.PurchaseState
import com.btcmedusa.perseverus.Recommendation
import com.btcmedusa.perseverus.ReportStatus
import com.btcmedusa.perseverus.Severity
import com.btcmedusa.perseverus.SeverityCounts
import io.bluewallet.blueberry.storage.KeyValueRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoinPrivacyTest {
    private val store = MapStore()
    private val sdk = FakePrivacySdk()

    private fun privacy() = CoinPrivacy(store, { 950_000 }, { sdk }, CoroutineScope(Dispatchers.Unconfined), pollMs = 1)

    @Test
    fun check_sends_only_confirmed_ungraded_coins_in_one_call() =
        runBlocking<Unit> {
            val privacy = privacy()
            privacy.check(listOf(coin("c:2", 900_001))).join()
            sdk.analyzed.clear()

            privacy.check(listOf(coin("a:0", 900_000), coin("b:1", 0), coin("c:2", 900_001))).join()

            assertEquals(listOf(listOf(InputRef("a", 0u, 900_000u, 50_000u))), sdk.analyzed)
            assertEquals(AnalyzeOptions(8u, 950_000u), sdk.options)
        }

    @Test
    fun saved_reports_load_without_the_sdk() =
        runBlocking<Unit> {
            sdk.ungraded = setOf("u")
            privacy().check(listOf(coin("a:0", 900_000), coin("u:0", 900_000))).join()

            val reopened = CoinPrivacy(store, { 950_000 }, { error("no SDK call expected") }, CoroutineScope(Dispatchers.Unconfined))
            reopened.load(listOf(coin("a:0", 900_000), coin("u:0", 900_000)))

            assertEquals(setOf("a:0"), reopened.reports.keys)
            val report = reopened.reports.getValue("a:0")
            assertEquals("C", report.grade)
            assertEquals(75, report.score)
            assertFalse(report.scoreIsExact)
            assertEquals("Avoid reuse", report.primaryRecommendation?.headline)
            assertEquals("Address reuse", report.findings.single().title)
            assertEquals("HIGH", report.findings.single().severity)
        }

    @Test
    fun saved_findings_keep_their_confidence() =
        runBlocking<Unit> {
            privacy().check(listOf(coin("a:0", 900_000))).join()

            val reopened = CoinPrivacy(store, { 950_000 }, { error("no SDK call expected") }, CoroutineScope(Dispatchers.Unconfined))
            reopened.load(listOf(coin("a:0", 900_000)))

            val finding =
                reopened.reports
                    .getValue("a:0")
                    .findings
                    .single()
            assertEquals("high confidence", finding.confidence)
        }

    @Test
    fun reports_saved_without_confidence_still_load() {
        store.set(
            "perseverus_report:a:0",
            """{"grade":"C","score":75,"primaryRecommendation":{"urgency":"soon","headline":"Avoid reuse","detail":"Use a fresh address."},""" +
                """"findings":[{"title":"Address reuse","severity":"HIGH","description":"Reused.","recommendation":"Don't."}]}""",
        )
        val privacy = privacy()

        privacy.load(listOf(coin("a:0", 900_000)))

        val report = privacy.reports.getValue("a:0")
        assertEquals("soon", report.primaryRecommendation?.urgency)
        assertEquals("Address reuse", report.findings.single().title)
        assertNull(report.findings.single().confidence)
    }

    @Test
    fun urgency_labels_are_readable() {
        assertEquals("Act now", urgencyLabel("immediate"))
        assertEquals("Act soon", urgencyLabel("soon"))
        assertEquals("When convenient", urgencyLabel("when-convenient"))
        assertEquals("Looks good", urgencyLabel("positive"))
        assertEquals("For info", urgencyLabel("neutral"))
        assertEquals("Later", urgencyLabel("later"))
    }

    @Test
    fun insufficient_tokens_opens_the_buy_sheet() =
        runBlocking<Unit> {
            sdk.balance = 0
            val privacy = privacy()
            privacy.check(listOf(coin("a:0", 900_000))).join()
            assertNotNull(privacy.buying)
        }

    @Test
    fun unavailable_plan_shows_inline_and_is_offered_again() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.buyError = PerseverusException.Server(403u, "plan_unavailable: the dev plan is only sold by test servers")
            val privacy = privacy()
            privacy.check(listOf(coin("a:0", 900_000))).join()

            privacy.buy(Plan.DEV).join()

            assertEquals("Dev isn't available right now", privacy.buying?.error)
            assertNull(privacy.buying?.purchase)
            assertTrue(store.values.isEmpty())
            privacy.closeBuy()
            privacy.check(listOf(coin("a:0", 900_000))).join()
            assertNull(privacy.buying?.error)
            assertTrue(Plan.DEV in PRIVACY_PLANS)
        }

    @Test
    fun paid_purchase_is_redeemed_and_the_check_runs_again() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.states = ArrayDeque(listOf(PurchaseState.PENDING, PurchaseState.PAID))
            val privacy = privacy()
            privacy.check(listOf(coin("a:0", 900_000))).join()

            privacy.buy(Plan.ONETIME).join()

            assertEquals(listOf("ln_fake"), sdk.redeemed)
            assertNull(privacy.buying)
            assertEquals(2, sdk.analyzed.size)
            assertEquals(99, privacy.balance)
            assertEquals("C", privacy.reports["a:0"]?.grade)
        }

    @Test
    fun redeem_retries_after_a_network_error() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.states = ArrayDeque(listOf(PurchaseState.PAID, PurchaseState.PAID))
            sdk.redeemError = PerseverusException.Network("timed out")
            val privacy = privacy()
            privacy.check(listOf(coin("a:0", 900_000))).join()

            privacy.buy(Plan.ONETIME).join()

            assertEquals(listOf("ln_fake"), sdk.redeemed)
            assertNull(privacy.buying)
        }

    @Test
    fun failed_redeem_of_an_earlier_payment_does_not_ask_to_pay_again() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.pending += "ln_old"
            sdk.states = ArrayDeque(listOf(PurchaseState.PAID))
            sdk.redeemError = PerseverusException.Network("timed out")
            val privacy = privacy()

            privacy.check(listOf(coin("a:0", 900_000))).join()

            assertNull(privacy.buying)
            assertTrue(assertNotNull(privacy.message).retryable)
        }

    @Test
    fun expired_invoice_returns_to_the_plan_list() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.states = ArrayDeque(listOf(PurchaseState.EXPIRED))
            val privacy = privacy()
            privacy.check(listOf(coin("a:0", 900_000))).join()

            privacy.buy(Plan.TRIAL).join()

            assertNull(assertNotNull(privacy.buying).purchase)
            assertNotNull(privacy.buying?.error)
            assertTrue(sdk.redeemed.isEmpty())

            val restarted = privacy()
            restarted.check(listOf(coin("a:0", 900_000))).join()
            assertEquals(listOf("ln_fake"), sdk.statusCalls)
            assertNotNull(restarted.buying)
        }

    @Test
    fun opening_makes_no_sdk_calls_and_the_first_check_resumes_then_analyses() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.pending += "ln_old"
            sdk.states = ArrayDeque(listOf(PurchaseState.PAID))
            var connects = 0
            val privacy = CoinPrivacy(store, { 950_000 }, { sdk.also { connects++ } }, CoroutineScope(Dispatchers.Unconfined), pollMs = 1)

            privacy.load(listOf(coin("a:0", 900_000)))

            assertEquals(0, connects)
            assertTrue(sdk.calls.isEmpty())
            assertNull(privacy.balance)

            privacy.check(listOf(coin("a:0", 900_000))).join()

            assertEquals(1, connects)
            assertEquals(listOf("ln_old"), sdk.redeemed)
            assertTrue(sdk.calls.indexOf("redeem") < sdk.calls.indexOf("analyze"), sdk.calls.toString())
            assertEquals("C", privacy.reports["a:0"]?.grade)
            assertEquals(99, privacy.balance)
        }

    @Test
    fun failed_status_of_an_earlier_purchase_shows_retry_and_is_resumed_next_time() =
        runBlocking<Unit> {
            sdk.balance = 0
            sdk.pending += "ln_old"
            sdk.statusError = PerseverusException.Network("timed out")
            val privacy = privacy()

            privacy.check(listOf(coin("a:0", 900_000))).join()

            assertNull(privacy.buying)
            assertTrue(assertNotNull(privacy.message).retryable)
            assertTrue(sdk.analyzed.isEmpty())

            sdk.statusError = null
            sdk.states = ArrayDeque(listOf(PurchaseState.PAID))
            privacy.check(listOf(coin("a:0", 900_000))).join()

            assertEquals(listOf("ln_old"), sdk.redeemed)
            assertEquals("C", privacy.reports["a:0"]?.grade)
        }

    @Test
    fun purchase_whose_status_fails_permanently_does_not_block_the_check() =
        runBlocking<Unit> {
            sdk.pending += "ln_gone"
            sdk.statusError = PerseverusException.Server(404u, "not_found: unknown purchase")
            val privacy = privacy()

            privacy.check(listOf(coin("a:0", 900_000))).join()

            assertNull(privacy.message)
            assertEquals("C", privacy.reports["a:0"]?.grade)
        }

    @Test
    fun expired_and_redeemed_purchases_are_remembered_as_hashes_after_a_restart() =
        runBlocking<Unit> {
            sdk.pending += listOf("ln_expired_old", "ln_redeemed_old")
            sdk.states = ArrayDeque(listOf(PurchaseState.EXPIRED, PurchaseState.REDEEMED))
            privacy().check(listOf(coin("a:0", 900_000))).join()
            assertEquals(listOf("ln_expired_old", "ln_redeemed_old"), sdk.statusCalls)

            val restarted = privacy()
            restarted.check(listOf(coin("b:0", 900_000))).join()

            assertEquals(listOf("ln_expired_old", "ln_redeemed_old"), sdk.statusCalls)
            assertEquals("C", restarted.reports["b:0"]?.grade)
            assertFalse(store.values.any { (key, value) -> "ln_expired_old" in key + value || "ln_redeemed_old" in key + value })
        }

    @Test
    fun not_found_purchase_is_rechecked_after_a_restart() =
        runBlocking<Unit> {
            sdk.pending += "ln_gone"
            sdk.statusError = PerseverusException.Server(404u, "not_found: unknown purchase")

            privacy().check(listOf(coin("a:0", 900_000))).join()
            privacy().check(listOf(coin("b:0", 900_000))).join()

            assertEquals(listOf("ln_gone", "ln_gone"), sdk.statusCalls)
        }

    @Test
    fun unreadable_saved_purchases_are_treated_as_empty() =
        runBlocking<Unit> {
            store.set("perseverus_finished_purchases", "not json")
            sdk.balance = 0
            sdk.pending += "ln_old"
            sdk.states = ArrayDeque(listOf(PurchaseState.PAID))

            val privacy = privacy()
            privacy.check(listOf(coin("a:0", 900_000))).join()

            assertNull(privacy.message)
            assertEquals(listOf("ln_old"), sdk.redeemed)
        }

    @Test
    fun network_errors_are_retryable_and_others_are_readable() =
        runBlocking<Unit> {
            val privacy = privacy()
            sdk.analyzeError = PerseverusException.Network("timed out")
            privacy.check(listOf(coin("a:0", 900_000))).join()
            assertTrue(assertNotNull(privacy.message).retryable)

            sdk.analyzeError = PerseverusException.Storage("parse /secret/path")
            privacy.check(listOf(coin("a:0", 900_000))).join()
            val message = assertNotNull(privacy.message)
            assertFalse(message.retryable)
            assertFalse("/secret/path" in message.text)
        }
}

private fun coin(
    key: String,
    height: Int,
) = WalletUtxoRow(
    key = key,
    txid = key.substringBefore(':'),
    vout = key.substringAfter(':').toInt(),
    outpointShort = key,
    valueSats = 50_000,
    scriptPubKey = byteArrayOf(),
    amountLabel = "",
    height = height,
    ageLabel = "",
    valueBar = "",
    name = null,
    isChange = false,
)

private class MapStore : KeyValueRepository {
    val values = mutableMapOf<String, String>()

    override fun get(key: String) = values[key]

    override fun set(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun delete(key: String) {
        values.remove(key)
    }
}

private class FakePrivacySdk : PrivacySdk {
    var balance = 10
    val analyzed = mutableListOf<List<InputRef>>()
    var options: AnalyzeOptions? = null
    var ungraded = emptySet<String>()
    var analyzeError: Exception? = null
    var buyError: Exception? = null
    var redeemError: Exception? = null
    var states = ArrayDeque<PurchaseState>()
    val pending = mutableListOf<String>()
    val redeemed = mutableListOf<String>()
    val calls = mutableListOf<String>()

    override suspend fun balance(): Int {
        calls += "balance"
        return balance
    }

    override suspend fun analyze(
        inputs: List<InputRef>,
        options: AnalyzeOptions,
    ): AnalysisResult {
        calls += "analyze"
        analyzed += inputs
        this.options = options
        analyzeError?.let { throw it }
        if (balance < inputs.size) throw PerseverusException.InsufficientTokens(inputs.size.toUInt(), balance.toUInt())
        balance -= inputs.size
        return AnalysisResult(inputs.map(::report), inputs.size.toUInt(), 0u, 0u)
    }

    override suspend fun buy(plan: Plan): Purchase {
        buyError?.let { throw it }
        pending += "ln_fake"
        return Purchase("ln_fake", PayMethod.LIGHTNING, plan, 1u, 100u, "lnbc1fake", 70u, 2_000_000_000u)
    }

    override suspend fun pending(): List<String> {
        calls += "pending"
        return pending.toList()
    }

    var statusError: Exception? = null
    val statusCalls = mutableListOf<String>()

    override suspend fun status(purchaseId: String): PurchaseState {
        statusCalls += purchaseId
        statusError?.let { throw it }
        return states.removeFirstOrNull() ?: PurchaseState.EXPIRED
    }

    override suspend fun redeem(purchaseId: String) {
        calls += "redeem"
        redeemError?.let {
            redeemError = null
            throw it
        }
        redeemed += purchaseId
        pending -= purchaseId
        balance += 100
    }

    override fun close() = Unit

    private fun report(input: InputRef) =
        PrivacyReport(
            schemaVersion = 1u,
            status = if (input.txid in ungraded) ReportStatus.UNGRADED else ReportStatus.GRADED,
            input = input,
            grade = "C",
            gradeBand = "C",
            score = 75u,
            scoreIsExact = false,
            profile = "transaction",
            primaryRecommendation = Recommendation("soon", "Avoid reuse", "Use a fresh address."),
            findings = listOf(Finding("reuse", "Address reuse", Severity.HIGH, "high confidence", "Reused.", "Don't.")),
            severityCounts = SeverityCounts(0u, 1u, 0u, 0u, 0u, 0u),
            includeInWalletAverage = true,
            rawTag = null,
            tokenSpent = true,
            error = null,
        )
}
