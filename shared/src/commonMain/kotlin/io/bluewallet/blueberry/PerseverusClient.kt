package io.bluewallet.blueberry

import com.btcmedusa.perseverus.AnalyzeOptions
import com.btcmedusa.perseverus.Config
import com.btcmedusa.perseverus.InputRef
import com.btcmedusa.perseverus.PayMethod
import com.btcmedusa.perseverus.Perseverus
import com.btcmedusa.perseverus.Plan
import com.btcmedusa.perseverus.Transport
import com.btcmedusa.perseverus.connectAsync
import io.bluewallet.blueberry.boot.isInMemorySqlitePath
import io.bluewallet.blueberry.storage.Database
import io.bluewallet.perseverus.EchaloteTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

@Suppress("TooGenericExceptionCaught")
private suspend fun connectPerseverus(dataDir: String): PrivacySdk =
    withContext(Dispatchers.IO) {
        val transport = EchaloteTransport()
        val config =
            Config(
                endpoint = PERSEVERUS_ENDPOINT,
                dataDir = dataDir,
                transport = Transport.Custom(transport),
                expectedServerPubkey = null,
                // A separate folder: on iOS the file helper behind ensureProvingKey excludes its folder from backups.
                provingKeyPath = ensureProvingKey("$dataDir-key"),
            )
        try {
            PerseverusSdk(connectAsync(config), transport)
        } catch (e: Throwable) {
            transport.close()
            throw e
        }
    }

private class PerseverusSdk(
    private val sdk: Perseverus,
    private val transport: EchaloteTransport,
) : PrivacySdk {
    override suspend fun balance() = sdk.tokenBalanceAsync().toInt()

    override suspend fun analyze(
        inputs: List<InputRef>,
        options: AnalyzeOptions,
    ) = sdk.analyzeInputsAsync(inputs, options)

    override suspend fun buy(plan: Plan) = sdk.buyTokensAsync(PayMethod.LIGHTNING, plan)

    override suspend fun pending() = sdk.pendingPurchasesAsync()

    override suspend fun status(purchaseId: String) = sdk.purchaseStatusAsync(purchaseId)

    override suspend fun redeem(purchaseId: String) {
        sdk.redeemAsync(purchaseId)
    }

    override fun close() {
        // Closing the transport waits for requests in flight, which can take minutes.
        CoroutineScope(Dispatchers.IO).launch {
            sdk.close()
            transport.close()
        }
    }
}
