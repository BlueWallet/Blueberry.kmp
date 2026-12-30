package io.bluewallet.blueberry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.btcmedusa.perseverus.AnalysisResult
import com.btcmedusa.perseverus.AnalyzeOptions
import com.btcmedusa.perseverus.InputRef
import com.btcmedusa.perseverus.PerseverusException
import com.btcmedusa.perseverus.Plan
import com.btcmedusa.perseverus.PrivacyReport
import com.btcmedusa.perseverus.Purchase
import com.btcmedusa.perseverus.PurchaseState
import com.btcmedusa.perseverus.ReportStatus
import io.bluewallet.blueberry.storage.KeyValueRepository
import io.bluewallet.perseverus.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/** The part of the Perseverus SDK the coins list uses. */
internal interface PrivacySdk {
    suspend fun balance(): Int

    suspend fun analyze(
        inputs: List<InputRef>,
        options: AnalyzeOptions,
    ): AnalysisResult

    /** Starts a Lightning purchase. */
    suspend fun buy(plan: Plan): Purchase

    suspend fun pending(): List<String>

    suspend fun status(purchaseId: String): PurchaseState

    suspend fun redeem(purchaseId: String)

    fun close()
}

/** Offered in every build, Dev included, even after the server refused it: it may come back. */
internal val PRIVACY_PLANS = listOf(Plan.TRIAL, Plan.ONETIME, Plan.DEV)

internal fun planName(plan: Plan): String =
    when (plan) {
        Plan.TRIAL -> "Trial"
        Plan.ONETIME -> "One-time"
        Plan.DEV -> "Dev"
        else -> plan.name
    }

@Serializable
internal data class SavedPrivacyReport(
    val grade: String,
    val score: Int? = null,
    val scoreIsExact: Boolean = false,
    val primaryRecommendation: SavedRecommendation? = null,
    val findings: List<SavedFinding> = emptyList(),
)

@Serializable
internal data class SavedRecommendation(
    val urgency: String,
    val headline: String,
    val detail: String,
)

@Serializable
internal data class SavedFinding(
    val title: String,
    val severity: String,
    val description: String,
    val recommendation: String,
    /** Null in reports saved before confidence was kept. */
    val confidence: String? = null,
)

internal data class PrivacyMessage(
    val text: String,
    val retryable: Boolean = false,
)

/** The open buy sheet. Without a [purchase] it lists the plans. */
internal data class BuyState(
    val needed: Int,
    val purchase: Purchase? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

private const val REPORT_KEY_PREFIX = "perseverus_report:"
private const val FINISHED_PURCHASES_KEY = "perseverus_finished_purchases"
private const val DECOYS_PER_INPUT = 8u
private val reportJson = Json { ignoreUnknownKeys = true }

/** Confirmed coins that have no saved grade. */
internal fun ungradedInputs(
    coins: List<WalletUtxoRow>,
    graded: Set<String>,
): List<InputRef> =
    coins
        .filter { it.height > 0 && it.key !in graded }
        .map { InputRef(it.txid, it.vout.toUInt(), it.height.toUInt(), it.valueSats.toULong()) }

/** Privacy grades and token purchases for the coins list. [scope] must be single-threaded. */
@Suppress("TooManyFunctions")
internal class CoinPrivacy(
    private val store: KeyValueRepository,
    private val chainTip: () -> Int?,
    private val connect: suspend () -> PrivacySdk,
    private val scope: CoroutineScope,
    private val pollMs: Long = 4_000,
) {
    var reports by mutableStateOf<Map<String, SavedPrivacyReport>>(emptyMap())
        private set
    var balance by mutableStateOf<Int?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var message by mutableStateOf<PrivacyMessage?>(null)
        private set
    var buying by mutableStateOf<BuyState?>(null)
        private set

    private val lock = Mutex()

    @Volatile private var sdk: PrivacySdk? = null

    @Volatile private var closed = false
    private var lastCoins = emptyList<WalletUtxoRow>()
    private var buyJob: Job? = null
    private var resumed = false

    // Purchases whose status failed for this run; the next start asks again.
    private val finished = mutableSetOf<String>()

    // The SDK keeps expired purchases in its pending list. Purchase ids are bearer credentials, so only hashes are saved.
    private val savedFinished: MutableSet<String> by lazy {
        runCatching {
            val saved = store.get(FINISHED_PURCHASES_KEY)
            if (saved == null) mutableSetOf() else Json.decodeFromString<MutableSet<String>>(saved)
        }.getOrDefault(mutableSetOf())
    }

    private fun rememberFinished(id: String) {
        if (savedFinished.add(sha256Hex(id.encodeToByteArray()))) {
            store.set(FINISHED_PURCHASES_KEY, Json.encodeToString(savedFinished.toList()))
        }
    }

    /** Reads saved grades. Never touches the SDK. */
    fun load(coins: List<WalletUtxoRow>) {
        val found =
            coins.filter { it.key !in reports }.mapNotNull { coin ->
                val json = store.get(REPORT_KEY_PREFIX + coin.key) ?: return@mapNotNull null
                runCatching { reportJson.decodeFromString<SavedPrivacyReport>(json) }.getOrNull()?.let { coin.key to it }
            }
        if (found.isNotEmpty()) reports = reports + found
    }

    fun check(coins: List<WalletUtxoRow>): Job {
        if (checking) return Job().apply { complete() }
        checking = true
        message = null
        lastCoins = coins
        return scope.launch {
            val error = attempt { lock.withLock { runCheck(coins) } }
            if (error != null) message = privacyMessage(error)
            checking = false
        }
    }

    fun buy(plan: Plan): Job {
        val sheet = buying
        if (sheet == null || sheet.busy || sheet.purchase != null) return Job().apply { complete() }
        buying = BuyState(sheet.needed, busy = true)
        val job =
            scope.launch {
                val error = attempt { payFor(plan, sheet.needed) }
                if (error != null) {
                    val unavailable =
                        error is PerseverusException.Server && error.status == 403.toUShort() && error.reason.startsWith("plan_unavailable")
                    val text = if (unavailable) "${planName(plan)} isn't available right now" else privacyMessage(error).text
                    buying = BuyState(sheet.needed, error = text)
                }
            }
        buyJob = job
        return job
    }

    fun closeBuy() {
        buyJob?.cancel()
        buyJob = null
        buying = null
    }

    fun close() {
        closed = true
        scope.cancel()
        sdk?.close()
        sdk = null
    }

    private suspend fun sdk(): PrivacySdk =
        sdk ?: withContext(NonCancellable) {
            // Stored before cancellation is observed, so close() can always close it.
            connect().also {
                sdk = it
                if (closed) it.close()
            }
        }.also {
            currentCoroutineContext().ensureActive()
            if (closed) throw CancellationException("closed")
        }

    private suspend fun runCheck(coins: List<WalletUtxoRow>) {
        load(coins)
        val inputs = ungradedInputs(coins, reports.keys)
        if (inputs.isEmpty()) {
            message = PrivacyMessage("No confirmed coins left to check")
            return
        }
        val sdk = sdk()
        if (!resumed) {
            // Purchases paid while the app was away. A failed redeem surfaces, so the user isn't asked to pay twice.
            resumePending(sdk)
            resumed = true
        }
        val options = AnalyzeOptions(decoysPerInput = DECOYS_PER_INPUT, chainTip = (chainTip() ?: 0).toUInt())
        try {
            val result =
                try {
                    sdk.analyze(inputs, options)
                } catch (e: PerseverusException.InsufficientTokens) {
                    // An invoice paid after its sheet was closed still counts.
                    if (!resumePending(sdk)) throw e
                    sdk.analyze(inputs, options)
                }
            save(result.reports)
        } catch (e: PerseverusException.InsufficientTokens) {
            balance = e.available.toInt()
            buying = BuyState(needed = e.needed.toInt())
            return
        } catch (e: PerseverusException) {
            attempt { balance = sdk.balance() }
            throw e
        }
        attempt { balance = sdk.balance() }
    }

    private fun save(fresh: List<PrivacyReport>) {
        val saved = mutableMapOf<String, SavedPrivacyReport>()
        for (report in fresh) {
            val keep = savedReport(report) ?: continue
            val key = "${report.input.txid}:${report.input.vout}"
            store.set(REPORT_KEY_PREFIX + key, reportJson.encodeToString(keep))
            saved[key] = keep
        }
        reports = reports + saved
        val missing = fresh.size - saved.size
        if (missing > 0) {
            val failed = fresh.any { it.status == ReportStatus.ERROR }
            val coins = if (missing == 1) "1 coin" else "$missing coins"
            message = PrivacyMessage(if (failed) "Couldn't grade $coins" else "No privacy grade for $coins", retryable = failed)
        }
    }

    private suspend fun resumePending(sdk: PrivacySdk): Boolean {
        var redeemed = false
        for (id in sdk.pending()) {
            if (id in finished || sha256Hex(id.encodeToByteArray()) in savedFinished) continue
            var state = PurchaseState.PENDING
            val statusError = attempt { state = sdk.status(id) }
            // Tor hiccups and server trouble are retried on the next check; a permanent error (e.g. 404) skips the purchase.
            if (statusError != null && statusError.isTransient()) throw statusError
            if (statusError != null) finished += id
            when (state) {
                // A failed redeem is thrown, so the user isn't asked to pay twice.
                PurchaseState.PAID -> {
                    withContext(NonCancellable) { sdk.redeem(id) }
                    redeemed = true
                }
                PurchaseState.EXPIRED, PurchaseState.REDEEMED -> rememberFinished(id)
                PurchaseState.PENDING -> Unit
            }
        }
        return redeemed
    }

    private suspend fun payFor(
        plan: Plan,
        needed: Int,
    ) {
        val sdk = lock.withLock { sdk() }
        val purchase = sdk.buy(plan)
        val id = purchase.purchaseId
        buying = BuyState(needed, purchase)
        var state = PurchaseState.PENDING
        var paid = false
        while (state == PurchaseState.PENDING) {
            delay(pollMs)
            // Network hiccups over Tor are common; keep polling while the sheet is open.
            val error =
                attempt {
                    state = if (paid) PurchaseState.PAID else sdk.status(id)
                    if (state == PurchaseState.PAID) {
                        paid = true
                        buying = BuyState(needed, purchase, busy = true)
                        withContext(NonCancellable) {
                            lock.withLock {
                                if (id in sdk.pending()) sdk.redeem(id)
                                attempt { balance = sdk.balance() }
                            }
                        }
                    }
                }
            if (error is PerseverusException.Network || (error != null && !paid)) {
                state = PurchaseState.PENDING
            } else if (error != null) {
                buying = BuyState(needed, error = "Paid, but the tokens couldn't be added yet. Tap Check privacy later to retry.")
                return
            }
        }
        if (!paid) {
            rememberFinished(id)
            buying = BuyState(needed, error = "This invoice expired. Pick a plan to get a new one.")
            return
        }
        buyJob = null
        buying = null
        check(lastCoins).join()
    }
}

/** Tor failures, rate limiting and server errors may pass on a retry; other errors are permanent for that purchase. */
private fun Throwable.isTransient(): Boolean =
    this is PerseverusException.Network ||
        (this is PerseverusException.Server && (status.toInt() == 429 || status.toInt() in 500..599))

private fun savedReport(report: PrivacyReport): SavedPrivacyReport? {
    val grade = report.grade
    if (report.status != ReportStatus.GRADED || grade == null) return null
    return SavedPrivacyReport(
        grade = grade,
        score = report.score?.toInt(),
        scoreIsExact = report.scoreIsExact,
        primaryRecommendation = report.primaryRecommendation?.let { SavedRecommendation(it.urgency, it.headline, it.detail) },
        findings = report.findings.map { SavedFinding(it.title, it.severity.name, it.description, it.recommendation, it.confidence) },
    )
}

/** Runs [block] and returns what it threw. Throwable, because a missing native library is an Error. */
@Suppress("TooGenericExceptionCaught")
private suspend fun attempt(block: suspend () -> Unit): Throwable? =
    try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        e
    }

/** Label for a recommendation's urgency: immediate | soon | when-convenient | positive | neutral. */
internal fun urgencyLabel(urgency: String): String =
    when (urgency) {
        "immediate" -> "Act now"
        "soon" -> "Act soon"
        "when-convenient" -> "When convenient"
        "positive" -> "Looks good"
        "neutral" -> "For info"
        else -> urgency.replaceFirstChar { it.uppercase() }
    }

/** Fixed wording: SDK reasons can carry purchase ids and file paths. */
internal fun privacyMessage(error: Throwable): PrivacyMessage =
    when (error) {
        is PerseverusException.Network -> PrivacyMessage("Couldn't reach the privacy service over Tor", retryable = true)
        is PerseverusException.Server ->
            PrivacyMessage("The privacy service returned an error (${error.status})", retryable = error.isTransient())
        is PerseverusException.Verification -> PrivacyMessage("The privacy service's answer couldn't be verified")
        is PerseverusException.InsufficientTokens -> PrivacyMessage("Not enough tokens")
        is PerseverusException.NotPaid -> PrivacyMessage("The invoice hasn't been paid yet")
        is PerseverusException.InvalidArgument -> PrivacyMessage("These coins can't be checked")
        is PerseverusException.Unsupported -> PrivacyMessage("Update the app to keep using privacy checks")
        is PerseverusException.Storage -> PrivacyMessage("Couldn't read the saved privacy tokens")
        is PerseverusException.Internal -> PrivacyMessage("The privacy check failed")
        is Error -> PrivacyMessage("Privacy checks aren't available on this device")
        else -> PrivacyMessage("The privacy check failed")
    }
