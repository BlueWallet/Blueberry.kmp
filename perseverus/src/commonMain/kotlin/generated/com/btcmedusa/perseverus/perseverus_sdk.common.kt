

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

class InternalException(message: String) : kotlin.Exception(message)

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
interface Disposable : AutoCloseable {
    fun destroy()
    override fun close() = destroy()
    companion object {
        internal fun destroy(vararg args: Any?) {
            for (arg in args) {
                when (arg) {
                    is Disposable -> arg.destroy()
                    is Iterable<*> -> {
                        for (element in arg) {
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
                }
            }
        }
    }
}

@OptIn(kotlin.contracts.ExperimentalContracts::class)
inline fun <T : Disposable?, R> T.use(block: (T) -> R): R {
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
object NoPointer















interface PerseverusInterface {
    
    /**
     * Track a purchase that was started elsewhere (another device, or a
     * checkout opened outside the app) so it can be polled and redeemed here.
     * `purchase_id` is the bearer id from `POST /v1/tokens/purchase`.
     */
    @Throws(PerseverusException::class)
    fun `addPurchase`(`purchaseId`: kotlin.String, `plan`: Plan)
    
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
    fun `analyzeInputs`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult
    
    /**
     * Start a purchase. Show `payment_request` to the user (BOLT11 as a QR
     * code, or open the checkout URL), then poll `purchase_status`.
     *
     * Lightning: `Trial` (1 token) or `Onetime` (100). Card: `Onetime`,
     * `Monthly` or `Yearly` (13 packs). The server sets the price.
     */
    @Throws(PerseverusException::class)
    fun `buyTokens`(`method`: PayMethod, `plan`: Plan): Purchase
    
    /**
     * Current server epoch month (YYYYMM).
     */
    @Throws(PerseverusException::class)
    fun `currentMonth`(): kotlin.UInt
    
    /**
     * Forget the grades cached on this device. The next analysis of those
     * coins looks them up again (and spends tokens). Normally never needed:
     * cached grades are what keep repeat analyses from revealing which block
     * a coin is in.
     */
    @Throws(PerseverusException::class)
    fun `forgetCachedGrades`()
    
    /**
     * Import a pack blob issued elsewhere (e.g. migrated from Sparrow, or
     * restored from a backup). The blob format is shared with Sparrow.
     *
     * `spent` is the per-token used bitmap if the source wallet tracked one
     * (Sparrow does); tokens marked spent there are never re-used here.
     */
    @Throws(PerseverusException::class)
    fun `importPack`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo
    
    @Throws(PerseverusException::class)
    fun `listPacks`(): List<PackInfo>
    
    /**
     * Purchases started but not yet redeemed (survive app restarts).
     */
    @Throws(PerseverusException::class)
    fun `pendingPurchases`(): List<kotlin.String>
    
    /**
     * Poll while the user pays: `Paid` means ready to `redeem`.
     */
    @Throws(PerseverusException::class)
    fun `purchaseStatus`(`purchaseId`: kotlin.String): PurchaseState
    
    /**
     * Claim a paid purchase: blind fresh tokens, have the server sign them,
     * unblind, and store the pack(s) locally. Returns one `PackInfo` per pack
     * (13 for a yearly plan). The claim goes over an isolated Tor circuit.
     */
    @Throws(PerseverusException::class)
    fun `redeem`(`purchaseId`: kotlin.String): List<PackInfo>
    
    /**
     * The server's OPRF public key (hex), for pinning on first use.
     */
    fun `serverPubkey`(): kotlin.String
    
    /**
     * Unspent tokens in currently active packs. Local; no network call
     * except fetching the current month.
     */
    @Throws(PerseverusException::class)
    fun `tokenBalance`(): kotlin.UInt
    
    companion object
}


expect open class Perseverus: Disposable, PerseverusInterface {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    /**
     * Track a purchase that was started elsewhere (another device, or a
     * checkout opened outside the app) so it can be polled and redeemed here.
     * `purchase_id` is the bearer id from `POST /v1/tokens/purchase`.
     */
    @Throws(PerseverusException::class)
    override fun `addPurchase`(`purchaseId`: kotlin.String, `plan`: Plan)
    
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
    override fun `analyzeInputs`(`inputs`: List<InputRef>, `options`: AnalyzeOptions): AnalysisResult
    
    /**
     * Start a purchase. Show `payment_request` to the user (BOLT11 as a QR
     * code, or open the checkout URL), then poll `purchase_status`.
     *
     * Lightning: `Trial` (1 token) or `Onetime` (100). Card: `Onetime`,
     * `Monthly` or `Yearly` (13 packs). The server sets the price.
     */
    @Throws(PerseverusException::class)
    override fun `buyTokens`(`method`: PayMethod, `plan`: Plan): Purchase
    
    /**
     * Current server epoch month (YYYYMM).
     */
    @Throws(PerseverusException::class)
    override fun `currentMonth`(): kotlin.UInt
    
    /**
     * Forget the grades cached on this device. The next analysis of those
     * coins looks them up again (and spends tokens). Normally never needed:
     * cached grades are what keep repeat analyses from revealing which block
     * a coin is in.
     */
    @Throws(PerseverusException::class)
    override fun `forgetCachedGrades`()
    
    /**
     * Import a pack blob issued elsewhere (e.g. migrated from Sparrow, or
     * restored from a backup). The blob format is shared with Sparrow.
     *
     * `spent` is the per-token used bitmap if the source wallet tracked one
     * (Sparrow does); tokens marked spent there are never re-used here.
     */
    @Throws(PerseverusException::class)
    override fun `importPack`(`blob`: kotlin.ByteArray, `method`: kotlin.String, `spent`: List<kotlin.Boolean>?): PackInfo
    
    @Throws(PerseverusException::class)
    override fun `listPacks`(): List<PackInfo>
    
    /**
     * Purchases started but not yet redeemed (survive app restarts).
     */
    @Throws(PerseverusException::class)
    override fun `pendingPurchases`(): List<kotlin.String>
    
    /**
     * Poll while the user pays: `Paid` means ready to `redeem`.
     */
    @Throws(PerseverusException::class)
    override fun `purchaseStatus`(`purchaseId`: kotlin.String): PurchaseState
    
    /**
     * Claim a paid purchase: blind fresh tokens, have the server sign them,
     * unblind, and store the pack(s) locally. Returns one `PackInfo` per pack
     * (13 for a yearly plan). The claim goes over an isolated Tor circuit.
     */
    @Throws(PerseverusException::class)
    override fun `redeem`(`purchaseId`: kotlin.String): List<PackInfo>
    
    /**
     * The server's OPRF public key (hex), for pinning on first use.
     */
    override fun `serverPubkey`(): kotlin.String
    
    /**
     * Unspent tokens in currently active packs. Local; no network call
     * except fetching the current month.
     */
    @Throws(PerseverusException::class)
    override fun `tokenBalance`(): kotlin.UInt
    

    companion object {
        
        /**
         * Configure transport, open local storage and fetch (and optionally pin)
         * the server's OPRF public key.
         */
        @Throws(PerseverusException::class)
        fun `connect`(`config`: Config): Perseverus
        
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
interface PerseverusTransport {
    
    @Throws(TransportException::class)
    fun `send`(`request`: TransportRequest): TransportResponse
    
    companion object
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
expect open class PerseverusTransportImpl: Disposable, PerseverusTransport {
    /**
     * This constructor can be used to instantiate a fake object. Only used for tests. Any
     * attempt to actually use an object constructed this way will fail as there is no
     * connected Rust object.
     */
    @Suppress("ConvertSecondaryConstructorToPrimary")
    constructor(noPointer: NoPointer)

    

    override fun destroy()
    override fun close()

    
    @Throws(TransportException::class)
    override fun `send`(`request`: TransportRequest): TransportResponse
    

    
    companion object
}





data class AnalysisResult (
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
    companion object
}




data class AnalyzeOptions (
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
    companion object
}



/**
 * The exits seen for one circuit tag.
 */

data class CircuitExits (
    var `circuit`: kotlin.String, 
    /**
     * One entry per request: the exit address, or `"refused"` if the server
     * didn't see the request come from a listed Tor exit.
     */
    var `exits`: List<kotlin.String>
) {
    companion object
}




data class Config (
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
    companion object
}




data class Finding (
    var `id`: kotlin.String, 
    var `title`: kotlin.String, 
    var `severity`: Severity, 
    var `confidence`: kotlin.String, 
    var `description`: kotlin.String, 
    var `recommendation`: kotlin.String
) {
    companion object
}



/**
 * One HTTP header.
 */

data class Header (
    var `name`: kotlin.String, 
    var `value`: kotlin.String
) {
    companion object
}



/**
 * One input of the transaction being analysed. `txid` is the FUNDING txid in
 * display (RPC / block-explorer) byte order; `block_height` is the height of
 * the block that confirmed it, from the wallet's own header store.
 */

data class InputRef (
    var `txid`: kotlin.String, 
    var `vout`: kotlin.UInt, 
    var `blockHeight`: kotlin.UInt, 
    var `valueSats`: kotlin.ULong?
) {
    companion object
}



/**
 * Metadata for one locally held pack (no secrets).
 */

data class PackInfo (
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
    companion object
}




data class PrivacyReport (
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
    companion object
}




data class Purchase (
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
    companion object
}




data class Recommendation (
    /**
     * immediate | soon | when-convenient | positive | neutral
     */
    var `urgency`: kotlin.String, 
    var `headline`: kotlin.String, 
    var `detail`: kotlin.String
) {
    companion object
}




data class ReportError (
    var `code`: kotlin.String, 
    var `message`: kotlin.String, 
    var `retryable`: kotlin.Boolean
) {
    companion object
}




data class SeverityCounts (
    var `critical`: kotlin.UInt, 
    var `high`: kotlin.UInt, 
    var `medium`: kotlin.UInt, 
    var `low`: kotlin.UInt, 
    var `info`: kotlin.UInt, 
    var `good`: kotlin.UInt
) {
    companion object
}




data class TransportCheck (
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
    companion object
}



/**
 * A request the SDK wants sent.
 */

data class TransportRequest (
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
    companion object
}



/**
 * The server's answer.
 */

data class TransportResponse (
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
    companion object
}






enum class PayMethod {
    
    LIGHTNING,
    CARD;
    companion object
}







sealed class PerseverusException: kotlin.Exception() {
    
    /**
     * Network or transport failure. Safe to retry.
     */
    class Network(
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
    /**
     * The server answered with an error.
     */
    class Server(
        val `status`: kotlin.UShort,
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "status=${ `status` }, reason=${ `reason` }"
    }
    
    /**
     * A server response failed a cryptographic check (DLEQ proof, codebook
     * id). Treat the server as untrusted; do not retry blindly.
     */
    class Verification(
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
    class InsufficientTokens(
        val `needed`: kotlin.UInt,
        val `available`: kotlin.UInt,
    ) : PerseverusException() {
        override val message
            get() = "needed=${ `needed` }, available=${ `available` }"
    }
    
    class NotPaid(
    ) : PerseverusException() {
        override val message
            get() = ""
    }
    
    class InvalidArgument(
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
    class Unsupported(
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
    class Storage(
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
    class Internal(
        val `reason`: kotlin.String,
    ) : PerseverusException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
}






enum class Plan {
    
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
    companion object
}








enum class PurchaseState {
    
    PENDING,
    PAID,
    REDEEMED,
    EXPIRED;
    companion object
}








enum class ReportStatus {
    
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
    companion object
}








enum class Severity {
    
    CRITICAL,
    HIGH,
    MEDIUM,
    LOW,
    INFO,
    GOOD;
    companion object
}







sealed class Transport: Disposable  {
    
    /**
     * Route everything through a Tor SOCKS proxy (fails closed if Tor is
     * down). `socks_proxy` defaults to `socks5h://127.0.0.1:9050`.
     */
    data class Tor(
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
    
    data object Direct : Transport()  {
        override fun destroy() = Unit
    }
    
    
    
    /**
     * The wallet sends every request itself, e.g. over its own Tor client.
     * The SDK then never opens a network connection of its own. See
     * [`PerseverusTransport`] for the rules the transport must follow.
     */
    data class Custom(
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
sealed class TransportException: kotlin.Exception() {
    
    class Failed(
        val `reason`: kotlin.String,
    ) : TransportException() {
        override val message
            get() = "reason=${ `reason` }"
    }
    
}






enum class TransportVerdict {
    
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
    companion object
}































/**
 * Check that `transport` sends requests with different circuit tags over
 * different Tor circuits, against `endpoint` (the server's clearnet
 * `https://` address; a `.onion` has no exit relay to compare).
 *
 * Sends `circuits` × 2 requests (`circuits` between 4 and 32; 8 is a good
 * choice). Blocking: Tor builds a circuit per tag, so it takes a while.
 */
@Throws(PerseverusException::class)
expect fun `checkTransport`(`endpoint`: kotlin.String, `transport`: PerseverusTransport, `circuits`: kotlin.UInt): TransportCheck

/**
 * The fewest decoys per input `analyze_inputs` accepts (8 is recommended).
 */
expect fun `minDecoysPerInput`(): kotlin.UInt

