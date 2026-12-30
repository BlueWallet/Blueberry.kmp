# Perseverus over echalote: Transport.Custom and a token-free end-to-end check on desktop

Date: 2026-12-12
Status: draft for user review
Branch: `feat/perseverus-sdk` (PR #91), in the worktree `/workspace/blueberry-perseverus`. Same branch, not stacked.

## Goal

Send the Perseverus SDK's HTTP requests through Blueberry's own Tor client (echalote), with one Tor circuit per SDK circuit tag, and prove it end to end on desktop with a real `analyzeInputs` call, stopping at the point where tokens would be needed.

## Approved decisions (user, 2026-12-12)

- Approach A: the transport and the client helper live in `:perseverus` commonMain (android + jvm).
- No spend: no `buyTokens`, no payment, no redeem.
- `expectedServerPubkey` is left null (no pin).
- The end-to-end check is a desktop `jvmTest` that runs only when `PERSEVERUS_LIVE=1`. No Settings row, no change to self-diagnostics.
- The 4 deferred Glados findings on #91 stay deferred.

## Out of scope

- Any UI, Settings row, or diagnostics change.
- iOS (the SDK is not linked on iOS).
- Wiring the transport into app flows (coin sheet, send). The app does not call the new code yet.
- Tokens: `buyTokens`, `purchaseStatus`, `redeem`, `importPack`, and any paid analysis.
- Pinning the server key.
- The #91 Glados findings.
- Unit tests with mocked Tor. Tor behaviour is checked against real Tor only.

## 1. Echalote submodule bump

- `vendor/echalote.kmp` is pinned at `6b830fd`. Move it to `51b796c` (echalote master, merge of PR #22), which descends from `6b830fd` and only adds the isolation API. No version change is needed: `settings.gradle.kts` substitutes `io.bluewallet:echalote` with the composite build.
- New API used: `Echalote.fetch(url, abort, method, headers, body, isolation, onProgress)` and `suspend fun Echalote.closeIsolation(isolation)`. Existing callers (`Rocketx`, `TorCheck`, broadcast) are unaffected; the existing Tor tests must still pass.

## 2. `EchaloteTransport` (`perseverus/src/commonMain/kotlin/io/bluewallet/perseverus/EchaloteTransport.kt`)

`:perseverus` gains `implementation(libs.echalote)` and `implementation(libs.kotlinx.coroutines.core)`.

`class EchaloteTransport : PerseverusTransport, AutoCloseable`, implementing `send(request: TransportRequest): TransportResponse`.

**Threading.** The SDK is blocking and calls `send` on the thread that called the SDK method, including up to 6 Rust worker threads during `analyzeInputs`. `send` therefore bridges with `runBlocking { ... }`, which is safe because those are plain threads, not coroutine threads. SDK calls must never run on the UI thread.

**Request mapping.**
- `url`, `method` and `body` pass through unchanged.
- `headers` (`List<Header>`) becomes a `Map<String, String>`. A repeated name keeps the last value; the SDK does not send repeated names.
- `isolation = request.circuit`.
- A fresh `Abort()` is created per request, so a timeout can cancel the fetch.

**Timeout.** `request.timeoutMs` when it is not 0. When it is 0, the default is **120 000 ms**, because a Tor circuit build plus a filter download of tens to hundreds of KB can take tens of seconds. The limit is enforced with `withTimeout`; when it fires, the request's `Abort` is aborted.

**Response mapping.**
- Any HTTP status, including 4xx and 5xx and `403 tor_required`, is returned as a `TransportResponse` with that status. The SDK reads the server's error from the body and retries `tor_required` itself.
- Status is converted to `UShort`.
- Response headers become `List<Header>`. Echalote decodes chunked and gzip/deflate bodies but leaves `Content-Encoding`, `Content-Length` and `Transfer-Encoding` as received, so those three headers are dropped; otherwise the SDK would see framing that no longer matches the body.
- `TransportException.Failed(reason)` is thrown only when there is no response: timeouts, abort, DNS/TLS/circuit failures, and any other exception from `Echalote.fetch`. The reason is the exception message.

**Idle-tag cleanup.** The SDK gives every filters request, spend, revocation fetch and purchase a fresh tag and never says when a tag is finished. Each tag holds an exit circuit and a TLS session, so they must be closed.
- The transport keeps, per tag, the number of requests in flight and the time the last one finished.
- When a request finishes (success or failure), it decrements the tag's in-flight count and then closes every *other* tag that has 0 in flight and has been idle for more than **60 s**, each with `Echalote.closeIsolation(tag)`. Closing happens inside the same `runBlocking`, after the fetches settled, which is echalote's rule.
- A request for a tag that is being closed waits for that close to finish, so a late close cannot drop a new request's session.
- There is no background timer. Tags left at the end are closed by `close()`, which closes every tag (call it after the SDK call has returned).
- A tag reused within 60 s keeps its circuit, which the SDK allows.

## 3. Proving key `pk.bin`

- Copy `vendor/perseverus-sdk/assets/circuit-v11/pk.bin` (4,394,320 bytes, SHA-256 `2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483`) to `perseverus/src/jvmMain/resources/circuit-v11/pk.bin` and add it to `perseverus/SHA256SUMS`.
- Android packaging of the key is not needed for this desktop-only step and is left for the Android step.
- `provingKeyPath` must be a real file path, so the resource is copied out: `ensureProvingKey(dir: String): String` writes it to `<dir>/pk.bin` if it is missing or its SHA-256 differs, and returns that path. The copy goes outside `dataDir` so backups of the token directory do not carry 4.4 MB.

## 4. `dataDir` per platform

The SDK keeps token packs in `dataDir`, and losing it loses the tokens, so it must be backed up.

| Platform | App data directory | `dataDir` |
|---|---|---|
| Desktop | `blueberry.data/` (working directory, see `desktopApp/.../main.kt`) | `blueberry.data/perseverus` |
| Android | `filesDir`, which is included in auto backup (`allowBackup="true"`, no backup rules excluding it) | `<filesDir>/perseverus` |
| iOS | not in scope | |

Never use Android `noBackupFilesDir`. In this step only the live test uses a `dataDir`: a fresh temporary directory, deleted at the end, so the test starts with 0 tokens.

## 5. Live test (`perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/PerseverusLiveTest.kt`)

- Runs only when the environment variable `PERSEVERUS_LIVE=1`; otherwise it is skipped, so CI and normal `jvmTest` runs never touch Tor.
- Inputs from the environment: `PERSEVERUS_COIN=<txid>:<vout>:<height>[:<valueSats>]` and `PERSEVERUS_TIP=<chainTip>`. The test fails with a clear message if `PERSEVERUS_LIVE=1` and either is missing.
- Real Tor only, through echalote; no mocks. One transport instance for the whole test, closed at the end.
- Steps, in order, each timed and printed (`perseverus-live: <step> <ms> ms ...`):
  1. **Transport check.** `checkTransport("https://api.btcmedusa.com", transport, 8u)`. Expect `verdict == PASS`. Print `distinctExits`, `sharedExits`, `refusedRequests`. `FAIL` fails the test. `INCONCLUSIVE` makes the test re-run the check once; if it is still not PASS, the test fails and says so.
  2. **Connect.** `Perseverus.connect(Config(endpoint = "https://api.btcmedusa.com", dataDir = <temp dir>, transport = Transport.Custom(transport), expectedServerPubkey = null, provingKeyPath = ensureProvingKey(<other temp dir>)))`. Then `serverPubkey()` and `currentMonth()` are printed, and `tokenBalance()` must be `0`.
  3. **Analyze.** `analyzeInputs(listOf(InputRef(...)), AnalyzeOptions(decoysPerInput = 8u, chainTip = tip))`. Expect `PerseverusException.InsufficientTokens`. Anything else fails the test and is printed: a success means the coin did not match the filter (UNGRADED) or was not covered, so the coin choice was wrong.
  4. **Cleanup.** Close the `Perseverus` object, then `transport.close()`, and print the total time.
- Tor start-up is included in the first timed step; the log says so.

## 6. Coin selection

- The coin is any mainnet output confirmed in 2026, found on a block explorer, from a transaction with few outputs. It does not need to belong to us.
- Its height must be inside the server's filter coverage (`filters.covered_ranges` from `GET /v1/meta`).
- The chain tip is the explorer's current height.
- The chosen coin and tip are recorded in the implementation report, and the test run confirms the coin matched (by reaching `InsufficientTokens`).

## 7. Verification

- `:perseverus:jvmTest` without `PERSEVERUS_LIVE` (the live test is skipped), `:shared:jvmTest`, `ktlintCheck`, `detekt`.
- The live test with `PERSEVERUS_LIVE=1` against real Tor, with its timing lines reported.
- `:androidApp:assembleDebug` to confirm the echalote bump and the new `:perseverus` dependencies build for Android. No Limrun: nothing in this step changes mobile UI or runtime behaviour.

## Risks

- **Timing.** Each tag builds its own exit circuit and TLS session, and one analysis uses several fresh tags. The timing log is the basis for judging this; no assumption is made before measuring.
- **Exit list.** The clearnet endpoint refuses exits not on Tor's exit list with `403 tor_required`. That is returned to the SDK as a response, and the SDK retries.
- **Idle close races.** Handled by waiting for an in-progress close of the same tag, as in section 2.
