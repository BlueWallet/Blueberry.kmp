

@file:Suppress("RemoveRedundantBackticks")

package com.btcmedusa.perseverus

// Common helper code.
//
// Ideally this would live in a separate .kt file where it can be unittested etc
// in isolation, and perhaps even published as a re-useable package.
//
// However, it's important that the details of how this helper code works (e.g. the
// way that different builtin types are passed across the FFI) exactly match what's
// expected by the Rust code on the other side of the interface. In practice right
// now that means coming from the exact some version of `uniffi` that was used to
// compile the Rust component. The easiest way to ensure this is to bundle the Kotlin
// helpers directly inline like we're doing here.

public class InternalException(message: String) : kotlin.Exception(message)

// Public interface members begin here.


// Interface implemented by anything that can contain an object reference.
//
// Such types expose a `destroy()` method that must be called to cleanly
// dispose of the contained objects. Failure to call this method may result
// in memory leaks.
//
// The easiest way to ensure this method is called is to use the `.use`
// helper method to execute a block and destroy the object at the end.
@OptIn(ExperimentalStdlibApi::class)
public interface Disposable : AutoCloseable {
    public fun destroy()
    override fun close(): Unit = destroy()
    public companion object {
        internal fun destroy(vararg args: Any?) {
            for (arg in args) {
                when (arg) {
                    is Disposable -> arg.destroy()
                    is ArrayList<*> -> {
                        for (idx in arg.indices) {
                            val element = arg[idx]
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Map<*, *> -> {
                        for (element in arg.values) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Array<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Iterable<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(kotlin.contracts.ExperimentalContracts::class)
public inline fun <T : Disposable?, R> T.use(block: (T) -> R): R {
    kotlin.contracts.contract {
        callsInPlace(block, kotlin.contracts.InvocationKind.EXACTLY_ONCE)
    }
    return try {
        block(this)
    } finally {
        try {
            // N.B. our implementation is on the nullable type `Disposable?`.
            this?.destroy()
        } catch (e: Throwable) {
            // swallow
        }
    }
}

/** Used to instantiate an interface without an actual pointer, for fakes in tests, mostly. */
public object NoPointer















public interface PerseverusInterface {
    
    /**
     * Track a purchase that was started elsewhere (another device, or a
     * checkout opened outside the app) so it can be polled and redeemed here.
     * `purchase_id` is the bearer id from `POST /v1/tokens/purchase`.
     */
    @Throws(PerseverusException::class)
    public fun `addPurchase`(`purchaseId`: kotlin.String, `plan`: Plan)
    
    /**
     * Async [`Perseverus::add_purchase`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `addPurchaseAsync`(`purchaseId`: kotlin.String, `plan`: Plan)
    
    /**
     * Analyse the inputs of a transaction before broadcast.
     *
     * Coins already graded on this device are answered locally, with no
     * request and no token spent (`token_spent` is false on those reports).
     * Spends one token per distinct funding transaction that is found in the
     * filters. Inputs that are ungraded (excluded by skip rules) or not
     * covered (no filter yet) cost nothing. Fails with `InsufficientTokens`
     * before spending anything if the balance is too low.
     */
    @Throws(PerseverusException::class)
    public fun `analyzeInputs`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult
    
    /**
     * Async [`Perseverus::analyze_inputs`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `analyzeInputsAsync`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult
    
    /**
     * Start a purchase. Show `payment_request` to the user (BOLT11 as a QR
     * code, or open the checkout URL), then poll `purchase_status`.
     *
     * Lightning: `Trial` (1 token) or `Onetime` (100). Card: `Onetime`,
     * `Monthly` or `Yearly` (13 packs). The server sets the price.
     */
    @Throws(PerseverusException::class)
    public fun `buyTokens`(`method`: PayMethod, `plan`: Plan): Purchase
    
    /**
     * Async [`Perseverus::buy_tokens`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `buyTokensAsync`(`method`: PayMethod, `plan`: Plan): Purchase
    
    /**
     * Current server epoch month (YYYYMM).
     */
    @Throws(PerseverusException::class)
    public fun `currentMonth`(): kotlin.UInt
    
    /**
     * Async [`Perseverus::current_month`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `currentMonthAsync`(): kotlin.UInt
    
    /**
     * Forget the grades cached on this device. The next analysis of those
     * coins looks them up again (and spends tokens). Normally never needed:
     * cached grades are what keep repeat analyses from revealing which block
     * a coin is in.
     */
    @Throws(PerseverusException::class)
    public fun `forgetCachedGrades`()
    
    /**
     * Async [`Perseverus::forget_cached_grades`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `forgetCachedGradesAsync`()
    
    /**
     * Import a pack blob issued elsewhere (e.g. migrated from Sparrow, or
     * restored from a backup). The blob format is shared with Sparrow.
     *
     * `spent` is the per-token used bitmap if the source wallet tracked one
     * (Sparrow does); tokens marked spent there are never re-used here.
     */
    @Throws(PerseverusException::class)
    public fun `importPack`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo
    
    /**
     * Async [`Perseverus::import_pack`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `importPackAsync`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo
    
    @Throws(PerseverusException::class)
    public fun `listPacks`(): List<PackInfo>
    
    /**
     * Async [`Perseverus::list_packs`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `listPacksAsync`(): List<PackInfo>
    
    /**
     * Purchases started but not yet redeemed (survive app restarts).
     */
    @Throws(PerseverusException::class)
    public fun `pendingPurchases`(): List<kotlin.String>
    
    /**
     * Async [`Perseverus::pending_purchases`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `pendingPurchasesAsync`(): List<kotlin.String>
    
    /**
     * Poll while the user pays: `Paid` means ready to `redeem`.
     */
    @Throws(PerseverusException::class)
    public fun `purchaseStatus`(`purchaseId`: kotlin.String): PurchaseState
    
    /**
     * Async [`Perseverus::purchase_status`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `purchaseStatusAsync`(`purchaseId`: kotlin.String): PurchaseState
    
    /**
     * Claim a paid purchase: blind fresh tokens, have the server sign them,
     * unblind, and store the pack(s) locally. Returns one `PackInfo` per pack
     * (13 for a yearly plan). The claim goes over an isolated Tor circuit.
     */
    @Throws(PerseverusException::class)
    public fun `redeem`(`purchaseId`: kotlin.String): List<PackInfo>
    
    /**
     * Async [`Perseverus::redeem`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `redeemAsync`(`purchaseId`: kotlin.String): List<PackInfo>
    
    /**
     * The server's OPRF public key (hex), for pinning on first use.
     */
    public fun `serverPubkey`(): kotlin.String
    
    /**
     * Unspent tokens in currently active packs. Local; no network call
     * except fetching the current month.
     */
    @Throws(PerseverusException::class)
    public fun `tokenBalance`(): kotlin.UInt
    
    /**
     * Async [`Perseverus::token_balance`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public suspend fun `tokenBalanceAsync`(): kotlin.UInt
    
    public companion object
}


public expect open class Perseverus: Disposable, PerseverusInterface {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    public constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    /**
     * Track a purchase that was started elsewhere (another device, or a
     * checkout opened outside the app) so it can be polled and redeemed here.
     * `purchase_id` is the bearer id from `POST /v1/tokens/purchase`.
     */
    @Throws(PerseverusException::class)
    public override fun `addPurchase`(`purchaseId`: kotlin.String, `plan`: Plan)
    
    /**
     * Async [`Perseverus::add_purchase`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `addPurchaseAsync`(`purchaseId`: kotlin.String, `plan`: Plan)
    
    /**
     * Analyse the inputs of a transaction before broadcast.
     *
     * Coins already graded on this device are answered locally, with no
     * request and no token spent (`token_spent` is false on those reports).
     * Spends one token per distinct funding transaction that is found in the
     * filters. Inputs that are ungraded (excluded by skip rules) or not
     * covered (no filter yet) cost nothing. Fails with `InsufficientTokens`
     * before spending anything if the balance is too low.
     */
    @Throws(PerseverusException::class)
    public override fun `analyzeInputs`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult
    
    /**
     * Async [`Perseverus::analyze_inputs`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `analyzeInputsAsync`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult
    
    /**
     * Start a purchase. Show `payment_request` to the user (BOLT11 as a QR
     * code, or open the checkout URL), then poll `purchase_status`.
     *
     * Lightning: `Trial` (1 token) or `Onetime` (100). Card: `Onetime`,
     * `Monthly` or `Yearly` (13 packs). The server sets the price.
     */
    @Throws(PerseverusException::class)
    public override fun `buyTokens`(`method`: PayMethod, `plan`: Plan): Purchase
    
    /**
     * Async [`Perseverus::buy_tokens`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `buyTokensAsync`(`method`: PayMethod, `plan`: Plan): Purchase
    
    /**
     * Current server epoch month (YYYYMM).
     */
    @Throws(PerseverusException::class)
    public override fun `currentMonth`(): kotlin.UInt
    
    /**
     * Async [`Perseverus::current_month`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `currentMonthAsync`(): kotlin.UInt
    
    /**
     * Forget the grades cached on this device. The next analysis of those
     * coins looks them up again (and spends tokens). Normally never needed:
     * cached grades are what keep repeat analyses from revealing which block
     * a coin is in.
     */
    @Throws(PerseverusException::class)
    public override fun `forgetCachedGrades`()
    
    /**
     * Async [`Perseverus::forget_cached_grades`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `forgetCachedGradesAsync`()
    
    /**
     * Import a pack blob issued elsewhere (e.g. migrated from Sparrow, or
     * restored from a backup). The blob format is shared with Sparrow.
     *
     * `spent` is the per-token used bitmap if the source wallet tracked one
     * (Sparrow does); tokens marked spent there are never re-used here.
     */
    @Throws(PerseverusException::class)
    public override fun `importPack`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo
    
    /**
     * Async [`Perseverus::import_pack`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `importPackAsync`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo
    
    @Throws(PerseverusException::class)
    public override fun `listPacks`(): List<PackInfo>
    
    /**
     * Async [`Perseverus::list_packs`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `listPacksAsync`(): List<PackInfo>
    
    /**
     * Purchases started but not yet redeemed (survive app restarts).
     */
    @Throws(PerseverusException::class)
    public override fun `pendingPurchases`(): List<kotlin.String>
    
    /**
     * Async [`Perseverus::pending_purchases`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `pendingPurchasesAsync`(): List<kotlin.String>
    
    /**
     * Poll while the user pays: `Paid` means ready to `redeem`.
     */
    @Throws(PerseverusException::class)
    public override fun `purchaseStatus`(`purchaseId`: kotlin.String): PurchaseState
    
    /**
     * Async [`Perseverus::purchase_status`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `purchaseStatusAsync`(`purchaseId`: kotlin.String): PurchaseState
    
    /**
     * Claim a paid purchase: blind fresh tokens, have the server sign them,
     * unblind, and store the pack(s) locally. Returns one `PackInfo` per pack
     * (13 for a yearly plan). The claim goes over an isolated Tor circuit.
     */
    @Throws(PerseverusException::class)
    public override fun `redeem`(`purchaseId`: kotlin.String): List<PackInfo>
    
    /**
     * Async [`Perseverus::redeem`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `redeemAsync`(`purchaseId`: kotlin.String): List<PackInfo>
    
    /**
     * The server's OPRF public key (hex), for pinning on first use.
     */
    public override fun `serverPubkey`(): kotlin.String
    
    /**
     * Unspent tokens in currently active packs. Local; no network call
     * except fetching the current month.
     */
    @Throws(PerseverusException::class)
    public override fun `tokenBalance`(): kotlin.UInt
    
    /**
     * Async [`Perseverus::token_balance`].
     */
    @Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
    public override suspend fun `tokenBalanceAsync`(): kotlin.UInt
    

    public companion object {
        
        /**
         * Configure transport, open local storage and fetch (and optionally pin)
         * the server's OPRF public key.
         */
        @Throws(PerseverusException::class)
        public fun `connect`(`config`: Config): Perseverus
        
    }
    
}




/**
 * A wallet-provided way to send the SDK's HTTP requests, e.g. over the
 * wallet's own Tor client. Implement it in Kotlin or Swift and pass it as
 * `Transport.Custom`.
 *
 * Rules:
 * * Route every request through Tor. Never fall back to a direct
 * connection: that would show the server the user's IP address.
 * * Requests with different `circuit` tags must use different Tor
 * circuits (different exit relays). Requests with the same tag may
 * share one.
 * * Return the response for any HTTP status; throw `TransportError` only
 * when there is no response.
 *
 * `send` is called on the thread that called the SDK method (the SDK is
 * blocking), so it may block: in Kotlin, `runBlocking { … }` inside `send`
 * is fine. The SDK may call it from several threads at once.
 */
public interface PerseverusTransport {
    
    @Throws(TransportException::class)
    public fun `send`(`request`: TransportRequest): TransportResponse
    
    public companion object
}


/**
 * A wallet-provided way to send the SDK's HTTP requests, e.g. over the
 * wallet's own Tor client. Implement it in Kotlin or Swift and pass it as
 * `Transport.Custom`.
 *
 * Rules:
 * * Route every request through Tor. Never fall back to a direct
 * connection: that would show the server the user's IP address.
 * * Requests with different `circuit` tags must use different Tor
 * circuits (different exit relays). Requests with the same tag may
 * share one.
 * * Return the response for any HTTP status; throw `TransportError` only
 * when there is no response.
 *
 * `send` is called on the thread that called the SDK method (the SDK is
 * blocking), so it may block: in Kotlin, `runBlocking { … }` inside `send`
 * is fine. The SDK may call it from several threads at once.
 */
public expect open class PerseverusTransportImpl: Disposable, PerseverusTransport {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    public constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    @Throws(TransportException::class)
    public override fun `send`(`request`: TransportRequest): TransportResponse
    

    
    public companion object
}





public data class AnalysisResult (
    /**
     * One report per input, in the same order as the request.
     */
    var `reports`: List<PrivacyReport>, 
    /**
     * Tokens consumed by this call (one per matched funding transaction).
     */
    var `tokensSpent`: kotlin.UInt, 
    /**
     * Filters downloaded (real + decoy).
     */
    var `filtersDownloaded`: kotlin.UInt, 
    var `bytesDownloaded`: kotlin.ULong
) {
    public companion object
}




public data class AnalyzeOptions (
    /**
     * Decoy blocks fetched per real funding block. Higher = more privacy,
     * more bandwidth (each filter is tens to hundreds of KB). Minimum 4
     * (`analyze_inputs` refuses less); 8 is recommended, as Sparrow uses.
     */
    var `decoysPerInput`: kotlin.UInt, 
    /**
     * Current chain tip height (upper bound for decoy selection).
     */
    var `chainTip`: kotlin.UInt
) {
    public companion object
}



/**
 * The exits seen for one circuit tag.
 */

public data class CircuitExits (
    var `circuit`: kotlin.String, 
    /**
     * One entry per request: the exit address, or `"refused"` if the server
     * didn't see the request come from a listed Tor exit.
     */
    var `exits`: List<kotlin.String>
) {
    public companion object
}




public data class Config (
    /**
     * Server base URL, e.g. the `.onion` service (prod) or a dev host.
     */
    var `endpoint`: kotlin.String, 
    /**
     * Directory where the SDK keeps token packs and the cached proving key.
     * Back it up with the wallet: losing it loses the tokens.
     */
    var `dataDir`: kotlin.String, 
    var `transport`: Transport, 
    /**
     * Optional pinned OPRF public key (hex). If set, `connect` refuses a
     * server presenting a different key.
     */
    var `expectedServerPubkey`: kotlin.String?, 
    /**
     * Path to the Groth16 proving key (`pk.bin`, ~4 MB) shipped with the app.
     * Wallets should bundle it, as Sparrow does: production servers don't
     * serve it, and a key downloaded from the server could be swapped by a
     * malicious server. If `None`, the SDK falls back to `GET /circuit/pk`
     * and caches the result in `data_dir`.
     */
    var `provingKeyPath`: kotlin.String?
) : Disposable {
    override fun destroy() {
        Disposable.destroy(
            this.`endpoint`,
            this.`dataDir`,
            this.`transport`,
            this.`expectedServerPubkey`,
            this.`provingKeyPath`,
        )
    }
    public companion object
}




public data class Finding (
    var `id`: kotlin.String, 
    var `title`: kotlin.String, 
    var `severity`: Severity, 
    var `confidence`: kotlin.String, 
    var `description`: kotlin.String, 
    var `recommendation`: kotlin.String
) {
    public companion object
}



/**
 * One HTTP header.
 */

public data class Header (
    var `name`: kotlin.String, 
    var `value`: kotlin.String
) {
    public companion object
}



/**
 * One input of the transaction being analysed. `txid` is the FUNDING txid in
 * display (RPC / block-explorer) byte order; `block_height` is the height of
 * the block that confirmed it, from the wallet's own header store.
 */

public data class InputRef (
    var `txid`: kotlin.String, 
    var `vout`: kotlin.UInt, 
    var `blockHeight`: kotlin.UInt, 
    var `valueSats`: kotlin.ULong?
) {
    public companion object
}



/**
 * Metadata for one locally held pack (no secrets).
 */

public data class PackInfo (
    var `packId`: kotlin.ULong, 
    var `size`: kotlin.UInt, 
    var `remaining`: kotlin.UInt, 
    var `startMonth`: kotlin.UInt, 
    var `expirationMonth`: kotlin.UInt, 
    var `method`: kotlin.String, 
    var `acquiredAt`: kotlin.ULong, 
    /**
     * True if `start_month <= current_month <= expiration_month` and the
     * pack isn't revoked.
     */
    var `active`: kotlin.Boolean, 
    /**
     * True if the pack was revoked (e.g. its card payment was reversed).
     * Its tokens can't be spent.
     */
    var `revoked`: kotlin.Boolean
) {
    public companion object
}




public data class PrivacyReport (
    var `schemaVersion`: kotlin.UInt, 
    var `status`: ReportStatus, 
    var `input`: InputRef, 
    var `grade`: kotlin.String?, 
    var `gradeBand`: kotlin.String?, 
    var `score`: kotlin.UInt?, 
    var `scoreIsExact`: kotlin.Boolean, 
    var `profile`: kotlin.String, 
    var `primaryRecommendation`: Recommendation?, 
    var `findings`: List<Finding>, 
    var `severityCounts`: SeverityCounts, 
    var `includeInWalletAverage`: kotlin.Boolean, 
    var `rawTag`: kotlin.String?, 
    var `tokenSpent`: kotlin.Boolean, 
    var `error`: ReportError?
) {
    public companion object
}




public data class Purchase (
    /**
     * Bearer credential for claiming the pack. The SDK also stores it.
     */
    var `purchaseId`: kotlin.String, 
    var `method`: PayMethod, 
    var `plan`: Plan, 
    /**
     * Packs this purchase redeems (13 for `Yearly`, otherwise 1).
     */
    var `packs`: kotlin.UInt, 
    /**
     * Total tokens across those packs.
     */
    var `tokens`: kotlin.UInt, 
    /**
     * BOLT11 invoice (Lightning) or checkout URL (Card).
     */
    var `paymentRequest`: kotlin.String, 
    var `amountSat`: kotlin.ULong?, 
    var `expiresAt`: kotlin.ULong?
) {
    public companion object
}




public data class Recommendation (
    /**
     * immediate | soon | when-convenient | positive | neutral
     */
    var `urgency`: kotlin.String, 
    var `headline`: kotlin.String, 
    var `detail`: kotlin.String
) {
    public companion object
}




public data class ReportError (
    var `code`: kotlin.String, 
    var `message`: kotlin.String, 
    var `retryable`: kotlin.Boolean
) {
    public companion object
}




public data class SeverityCounts (
    var `critical`: kotlin.UInt, 
    var `high`: kotlin.UInt, 
    var `medium`: kotlin.UInt, 
    var `low`: kotlin.UInt, 
    var `info`: kotlin.UInt, 
    var `good`: kotlin.UInt
) {
    public companion object
}




public data class TransportCheck (
    var `verdict`: TransportVerdict, 
    /**
     * What the result means, in a sentence or three.
     */
    var `summary`: kotlin.String, 
    var `circuitsTested`: kotlin.UInt, 
    /**
     * Different exits among the tags' first answers.
     */
    var `distinctExits`: kotlin.UInt, 
    /**
     * Tags whose exit another tag had already used. Up to one per eight
     * tags is normal chance.
     */
    var `sharedExits`: kotlin.UInt, 
    /**
     * Requests the server refused as not coming from a listed Tor exit.
     */
    var `refusedRequests`: kotlin.UInt, 
    /**
     * Tags whose own requests arrived from more than one exit. Not a
     * failure: Tor may rebuild a circuit. Informational.
     */
    var `circuitsThatChangedExit`: kotlin.UInt, 
    var `results`: List<CircuitExits>
) {
    public companion object
}



/**
 * A request the SDK wants sent.
 */

public data class TransportRequest (
    /**
     * `"GET"` or `"POST"`.
     */
    var `method`: kotlin.String, 
    /**
     * Full URL, e.g. `https://api.btcmedusa.com/v1/meta`.
     */
    var `url`: kotlin.String, 
    var `headers`: List<Header>, 
    /**
     * Request body (JSON for POSTs; empty for GETs).
     */
    var `body`: kotlin.ByteArray, 
    /**
     * Requests with different `circuit` values MUST go over different Tor
     * circuits. Requests with the same value may share one. Looks like
     * `"spend-3f9ac1d2e4b07788"`.
     */
    var `circuit`: kotlin.String, 
    /**
     * Give up after this many milliseconds (0 = your default).
     */
    var `timeoutMs`: kotlin.ULong
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as TransportRequest
        if (`method` != other.`method`) return false
        if (`url` != other.`url`) return false
        if (`headers` != other.`headers`) return false
        if (!`body`.contentEquals(other.`body`)) return false
        if (`circuit` != other.`circuit`) return false
        if (`timeoutMs` != other.`timeoutMs`) return false

        return true
    }
    override fun hashCode(): Int {
        var result = `method`.hashCode()
        result = 31 * result + `url`.hashCode()
        result = 31 * result + `headers`.hashCode()
        result = 31 * result + `body`.contentHashCode()
        result = 31 * result + `circuit`.hashCode()
        result = 31 * result + `timeoutMs`.hashCode()
        return result
    }
    public companion object
}



/**
 * The server's answer.
 */

public data class TransportResponse (
    /**
     * HTTP status. Return the response for every status, including 4xx and
     * 5xx: the SDK reads the server's error message from the body.
     */
    var `status`: kotlin.UShort, 
    var `headers`: List<Header>, 
    var `body`: kotlin.ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as TransportResponse
        if (`status` != other.`status`) return false
        if (`headers` != other.`headers`) return false
        if (!`body`.contentEquals(other.`body`)) return false

        return true
    }
    override fun hashCode(): Int {
        var result = `status`.hashCode()
        result = 31 * result + `headers`.hashCode()
        result = 31 * result + `body`.contentHashCode()
        return result
    }
    public companion object
}






public enum class PayMethod {
    
    LIGHTNING,
    CARD;
    public companion object
}







public sealed class PerseverusException: kotlin.Exception() {
    
    /**
     * Network or transport failure. Safe to retry.
     */
    public class Network(
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    /**
     * The server answered with an error.
     */
    public class Server(
        public val `status`: kotlin.UShort,
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "status=${ `status` }, reason=${ `reason` }"
    }
    
    /**
     * A server response failed a cryptographic check (DLEQ proof, codebook
     * id). Treat the server as untrusted; do not retry blindly.
     */
    public class Verification(
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class InsufficientTokens(
        public val `needed`: kotlin.UInt,
        public val `available`: kotlin.UInt,
    ) : PerseverusException() {
        override val message: String
            get() = "needed=${ `needed` }, available=${ `available` }"
    }
    
    public class NotPaid(
    ) : PerseverusException() {
        override val message: String
            get() = ""
    }
    
    public class InvalidArgument(
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class Unsupported(
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class Storage(
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
    public class Internal(
        public val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
}






public enum class Plan {
    
    /**
     * One token (Lightning only).
     */
    TRIAL,
    /**
     * One 100-token pack, valid through the end of next month.
     */
    ONETIME,
    /**
     * Card subscription; one 100-token pack per month.
     */
    MONTHLY,
    /**
     * Card, paid once: 13 monthly packs (the rest of this month plus the next 12).
     */
    YEARLY,
    /**
     * Lightning, for integration testing: one 100-token pack at a token
     * price. Only test servers sell it; elsewhere `buyTokens` fails with
     * `Server` 403 `plan_unavailable`.
     */
    DEV;
    public companion object
}








public enum class PurchaseState {
    
    PENDING,
    PAID,
    REDEEMED,
    EXPIRED;
    public companion object
}








public enum class ReportStatus {
    
    /**
     * Tag decrypted and decoded.
     */
    GRADED,
    /**
     * Funding tx deliberately excluded from the filters (skip rules). Not a flag.
     */
    UNGRADED,
    /**
     * No filter exists for the funding block height. Not assessed.
     */
    NOT_COVERED,
    /**
     * The assessment failed; see `error`.
     */
    ERROR;
    public companion object
}








public enum class Severity {
    
    CRITICAL,
    HIGH,
    MEDIUM,
    LOW,
    INFO,
    GOOD;
    public companion object
}







public sealed class Transport: Disposable  {
    
    /**
     * Route everything through a Tor SOCKS proxy (fails closed if Tor is
     * down). `socks_proxy` defaults to `socks5h://127.0.0.1:9050`.
     */
    public data class Tor(
        val `socksProxy`: kotlin.String?,
    ) : Transport() {
        override fun destroy() {
            Disposable.destroy(
                this.`socksProxy`,
            )
        }
    }
    
    /**
     * Clearnet, for a server running on this machine only (`localhost`,
     * `127.0.0.0/8`, `::1`). `connect` refuses it for any other endpoint,
     * because the server would see the user's IP address.
     */
    
    public object Direct : Transport()  {
        override fun destroy(): Unit = Unit
    }
    
    
    
    /**
     * The wallet sends every request itself, e.g. over its own Tor client.
     * The SDK then never opens a network connection of its own. See
     * [`PerseverusTransport`] for the rules the transport must follow.
     */
    public data class Custom(
        val `transport`: PerseverusTransport,
    ) : Transport() {
        override fun destroy() {
            Disposable.destroy(
                this.`transport`,
            )
        }
    }
    
}







/**
 * Throw this when no response arrived (Tor not ready, circuit failed,
 * timeout). The SDK surfaces it as `PerseverusException.Network`.
 */
public sealed class TransportException: kotlin.Exception() {
    
    public class Failed(
        public val `reason`: kotlin.String,
    ) : TransportException() {
        override val message: String
            get() = "reason=${ `reason` }"
    }
    
}






public enum class TransportVerdict {
    
    /**
     * Different tags left Tor through different exits (allowing for the
     * occasional chance overlap).
     */
    PASS,
    /**
     * Isolation or Tor routing isn't working; `summary` says which.
     */
    FAIL,
    /**
     * More overlap than chance usually gives, but not clearly broken. Run
     * the check again; if it keeps coming back like this, treat it as a fail.
     */
    INCONCLUSIVE;
    public companion object
}































/**
 * Check that `transport` sends requests with different circuit tags over
 * different Tor circuits, against `endpoint` (the server's clearnet
 * `https://` address; a `.onion` has no exit relay to compare).
 *
 * Sends `circuits` × 2 requests (`circuits` between 4 and 32; 8 is a good
 * choice). Up to 8 tags are checked at once, each on its own thread, so
 * `transport.send` is called from several threads at the same time. With 8
 * tags it takes about as long as building one circuit and making two
 * requests over it. Blocking; `check_transport_async` is the async version.
 */
@Throws(PerseverusException::class)
public expect fun `checkTransport`(`endpoint`: kotlin.String, `transport`: PerseverusTransport, `circuits`: kotlin.UInt): TransportCheck

/**
 * Async [`crate::check_transport`].
 */
@Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
public expect suspend fun `checkTransportAsync`(`endpoint`: kotlin.String, `transport`: PerseverusTransport, `circuits`: kotlin.UInt): TransportCheck

/**
 * Async [`Perseverus::connect`].
 */
@Throws(PerseverusException::class, kotlin.coroutines.cancellation.CancellationException::class)
public expect suspend fun `connectAsync`(`config`: Config): Perseverus

/**
 * The fewest decoys per input `analyze_inputs` accepts (8 is recommended).
 */
public expect fun `minDecoysPerInput`(): kotlin.UInt

