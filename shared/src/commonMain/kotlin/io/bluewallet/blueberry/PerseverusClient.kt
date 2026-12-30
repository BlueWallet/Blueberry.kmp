package io.bluewallet.blueberry

import com.btcmedusa.perseverus.AnalyzeOptions
import com.btcmedusa.perseverus.Config
import com.btcmedusa.perseverus.InputRef
import com.btcmedusa.perseverus.PayMethod
import com.btcmedusa.perseverus.Perseverus
import com.btcmedusa.perseverus.Plan
import com.btcmedusa.perseverus.Transport
import io.bluewallet.blueberry.boot.isInMemorySqlitePath
import io.bluewallet.blueberry.storage.Database
import io.bluewallet.perseverus.EchaloteTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val PERSEVERUS_ENDPOINT = "https://api.btcmedusa.com"

/**
 * The Perseverus folder next to the wallet database, or null for an in-memory database.
 *
 * This folder holds the user's paid tokens: losing it loses them. Wallet backups must eventually include it.
 */
internal fun perseverusDataDir(databasePath: String): String? {
    val cut = databasePath.lastIndexOfAny(charArrayOf('/', '\\'))
    return if (isInMemorySqlitePath(databasePath) || cut < 0) null else databasePath.substring(0, cut) + "/perseverus"
}

internal fun createCoinPrivacy(
    db: Database,
    dataDir: String,
): CoinPrivacy =
    CoinPrivacy(
        store = db.keyValue,
        chainTip = { db.headers.tip()?.height },
        connect = { connectPerseverus(dataDir) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

/** Runs SDK work that outlives a cancelled caller. */
private val sdkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Held from opening an SDK instance until it is closed and its calls have finished. */
private val dataDirLock = Mutex()

/** Runs [block] in [sdkScope] and waits for it, so the caller is cancelled promptly while [block] runs to its end. */
internal suspend fun <T> awaitDetached(block: suspend () -> T): T = sdkScope.async { block() }.await()

@Suppress("TooGenericExceptionCaught")
private suspend fun connectPerseverus(dataDir: String): PrivacySdk =
    awaitDetached {
        dataDirLock.lock()
        var transport: EchaloteTransport? = null
        try {
            val t = EchaloteTransport()
            transport = t
            val config =
                Config(
                    endpoint = PERSEVERUS_ENDPOINT,
                    dataDir = dataDir,
                    transport = Transport.Custom(t),
                    expectedServerPubkey = null,
                    // A separate folder: on iOS the file helper behind ensureProvingKey excludes its folder from backups.
                    provingKeyPath = ensureProvingKey("$dataDir-key"),
                )
            PerseverusSdk(Perseverus.connect(config), t)
        } catch (e: Throwable) {
            try {
                transport?.close()
            } finally {
                dataDirLock.unlock()
            }
            throw e
        }
    }

private class PerseverusSdk(
    private val sdk: Perseverus,
    private val transport: EchaloteTransport,
) : PrivacySdk {
    private val lock = Mutex()
    private var active = 0
    private var closing = false
    private val idle = CompletableDeferred<Unit>()

    private suspend fun <T> call(block: () -> T): T =
        awaitDetached {
            lock.withLock {
                check(!closing) { "privacy SDK is closed" }
                active++
            }
            try {
                block()
            } finally {
                lock.withLock {
                    active--
                    if (closing && active == 0) idle.complete(Unit)
                }
            }
        }

    override suspend fun balance() = call { sdk.tokenBalance().toInt() }

    override suspend fun analyze(
        inputs: List<InputRef>,
        options: AnalyzeOptions,
    ) = call { sdk.analyzeInputs(inputs, options) }

    override suspend fun buy(plan: Plan) = call { sdk.buyTokens(PayMethod.LIGHTNING, plan) }

    override suspend fun pending() = call { sdk.pendingPurchases() }

    override suspend fun status(purchaseId: String) = call { sdk.purchaseStatus(purchaseId) }

    override suspend fun redeem(purchaseId: String) {
        call { sdk.redeem(purchaseId) }
    }

    @Suppress("TooGenericExceptionCaught")
    override fun close() {
        // Closing waits for calls in flight, which can take minutes.
        sdkScope.launch {
            val first =
                lock.withLock {
                    if (closing) {
                        false
                    } else {
                        closing = true
                        if (active == 0) idle.complete(Unit)
                        true
                    }
                }
            if (!first) return@launch
            try {
                idle.await()
                sdk.close()
                transport.close()
            } catch (_: Throwable) {
                // The data dir is released below either way.
            } finally {
                dataDirLock.unlock()
            }
        }
    }
}
