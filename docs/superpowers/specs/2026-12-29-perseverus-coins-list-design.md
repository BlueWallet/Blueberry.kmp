# Perseverus privacy grades on the coins list: design

Date: 2026-12-29
Branch: `feat/perseverus-sdk` (PR #91), on top of the uncommitted v0.3.0 + iOS work. Design approved by the user.

## Goal

Let the user grade the privacy of their coins from the coins list (Coin control screen) only, see saved grades as badges, and buy Perseverus tokens over Lightning when they run out.

## 1. Check privacy button

- The coins list header gets a "Check privacy" button that shows the current token balance (`tokenBalance`).
  It sits in the list's header section (`coin-control-header`), because the nav bar's trailing slot is taken by "Clear" and AGENTS.md keeps `PillButton` out of the nav bar.
- Tapping it collects every confirmed wallet coin (`height > 0`) without a saved grade as `InputRef(txid, vout, blockHeight, valueSats)`. Unconfirmed coins are skipped.
- One `analyzeInputsAsync` call with `AnalyzeOptions(decoysPerInput = 8u, chainTip = db.headers.tip())`.
- A spinner shows while it runs (about 45 s over Tor). The work belongs to `PeersRuntime`, so leaving the screen does not drop it.
- Errors show as a short message. `Network` offers Retry. Every other `PerseverusException` gets a readable message. Raw SDK reasons are not shown, since they can contain purchase ids or paths.

## 2. Badges

- Each report with status `GRADED` (the SDK's name for a successful report) and a grade is saved in `db.keyValue` under `perseverus_report:<txid>:<vout>` as JSON: grade, score, scoreIsExact, primaryRecommendation, findings.
- Each graded coin row on the coins list shows a small letter badge read from storage, with no SDK call. The send flow's coin picker is unchanged.
- Tapping a badge opens a sheet with the grade, the score (marked approximate when not exact), the primary recommendation, and numbered findings (title, severity, description, recommendation).

## 3. Out of tokens

- `InsufficientTokens` opens a buy sheet with three Lightning plans: Trial (1 token), One-time (100 tokens), Dev (100 cheap testing tokens). Dev is offered in every build.
- Picking a plan calls `buyTokensAsync(LIGHTNING, plan)` and shows a QR of `lightning:<paymentRequest>`, the amount in sats, the expiry, a Copy button, and an "Open in wallet" button that opens the `lightning:` URI with the platform URI handler.
- `purchaseStatusAsync` is polled every 4 s while the sheet is open. When paid: `redeemAsync`, refresh the balance, close the sheet, re-run the check.
- Opening the coins screen resumes `pendingPurchases()`: check each status and redeem the paid ones. A resumed purchase does not start a check on its own.
- `Server` 403 with reason `plan_unavailable` (the SDK formats it as `plan_unavailable: <message>`) shows "<plan> isn't available right now" inline and the user picks another plan. Nothing about availability is persisted.
- A network error while redeeming is retried. If an earlier paid purchase can't be redeemed when a check runs out of tokens, the error is shown instead of the buy sheet.
- An expired invoice returns to the plan list so the user can pick again.

## 4. SDK setup

- One lazily connected `Perseverus` per `PeersRuntime`, closed in `PeersRuntime.stop()`.
- Endpoint in one constant: `https://api.btcmedusa.com`.
- `dataDir` = `perseverus` next to `blueberry.sqlite` (filesDir on Android, Application Support on iOS, blueberry.data on desktop). A comment notes it holds the tokens and must eventually be in wallet backups.
- `Transport.Custom(EchaloteTransport())`, `provingKeyPath = ensureProvingKey("$dataDir-key")` (a sibling folder, because the iOS file helper excludes its folder from device backups), `expectedServerPubkey = null`.
- If the native library cannot load (for example Linux ARM64 desktop), the feature reports that it is unavailable instead of crashing.

## 5. Testing

- Unit tests against a fake SDK: coin selection, saving and loading reports, InsufficientTokens opening the buy sheet, plan_unavailable inline with nothing persisted, paid then redeem then re-run, plus resume, expiry and errors.
- One Limrun Android emulator run with a temporary fake SDK that is not left in the tree. No real invoices, payments or redemptions.

## Out of scope

Send flow integration, card payments, backing up the token folder.

## Follow-up 2026-12-29: urgency and confidence in the report sheet

- The report sheet shows the primary recommendation's `urgency` as a small pill above the headline: `immediate` → "Immediate", `soon` → "Soon", `when-convenient` → "When convenient", `positive` → "Positive", `neutral` → "Neutral". Any other value is shown as-is with its first letter capitalized. A blank urgency shows nothing.
- `SavedFinding` gains an optional `confidence: String? = null`, filled from the SDK `Finding.confidence`. Reports saved before this change have no `confidence` key and still load, with `confidence = null`.
- Each finding shows the confidence next to its severity, for example "High · high confidence". It is left out when the confidence is null or blank.

## Follow-up 2026-12-29: lazy connect

- Opening the coins screen makes no SDK/Tor connection and no SDK calls. It only loads saved reports from storage, so badges still show instantly.
- The SDK connects lazily on the first tap of "Check privacy".
- Until then the button reads just "Check privacy", with no balance. After the first connection it shows "Check privacy · N tokens" for the rest of the session.
- Resuming `pendingPurchases()` (check status, redeem paid ones, never start a check on its own) moves to that first tap, before the analysis. A failed redeem there is shown as an error, as it is when a check runs out of tokens, so the user isn't asked to pay twice.
- Unchanged: when a check runs out of tokens, it first tries to redeem earlier paid purchases, then opens the buy sheet.

## Follow-up 2026-12-30

Approved by the user.

1. **Report sheet opens fully expanded.** `PlatformModalSheet` (expect, Android, JVM, iOS) and `MaterialModalSheet` get an opt-in `startExpanded: Boolean = false`. Only the "Privacy grade" sheet enables it. Material uses `rememberModalBottomSheetState(skipPartiallyExpanded = true)`, so one Back press closes the sheet. iOS uses only the large detent, selected from the start, and keeps the existing scroll gate. The buy sheet, `CoinSheetHost`, `TxDetailFacts` and every other sheet keep their current behaviour.
2. **Urgency pill.** `immediate` → "Act now" (red), `soon` → "Act soon" (amber), `when-convenient` → "When convenient" (grey), `positive` → "Looks good" (green), `neutral` → "For info" (grey). Unknown values stay capitalized as before and grey; blank values show no pill. The pill reuses `SheetChipView` with dedicated colored kinds, whose text meets contrast requirements in light and dark themes. Existing coin chips keep their appearance.

Approaches considered: expanding every sheet (changes unrelated screens) or building a separate native report sheet (duplicates code). The opt-in flag is the smallest change limited to the report sheet.


## Follow-up 2026-12-30: Glados findings 2, 3 and 8

Approved by the user. Findings 1, 4, 5, 6 and 7 are not touched. No commits or pushes.

1. **Resume after a failed status check (finding 2).** `resumePending` no longer swallows status errors. If checking an earlier purchase fails with `Network` or `Server` 429 or 5xx, the error is thrown: the check shows its message and no buy sheet opens, and `resumed` stays false so the next check tries again. A `Server` 5xx/429 message gets a Retry action. Any other status error (`Server` 4xx such as 404 `not_found`, `Internal`, `Storage`, `Verification`, ...) is permanent for that purchase: it is skipped and marked finished for this run, so a stale pending purchase cannot block every check. The purchase stays in the SDK's pending list, so a later start asks again.
2. **One SDK instance per data dir at a time (finding 3).** `close()` stays non-blocking. One process-wide `Mutex` is held from opening an SDK instance until it is closed: connect acquires it, and the close job releases it after the calls in flight have finished and the SDK and transport are closed, even if closing fails. UniFFI async calls stop waiting when cancelled while the SDK worker thread keeps running, so `PerseverusSdk` uses the SDK blocking methods and counts calls in flight; a call after close is refused. Each blocking call, and connect, runs in a detached scope and is awaited, so a cancelled caller (for example closing the buy sheet during `buy`) sees the cancellation and does not continue, while the call stays counted. If any step after acquiring the mutex fails during connect, the mutex is released. A second close() returns early. `CoinPrivacy.sdk()` stores the new instance inside `NonCancellable` and then checks cancellation, so an instance is never lost between connect and storing it, and `close()` closes it. `CoinPrivacy` keeps no global state.
3. **CI (finding 8).** The `jvm` job in `.github/workflows/test.yml` also runs `:perseverus:jvmTest`. Its checkout uses `submodules: recursive`, and the prebuilt libraries those tests read are committed.

## Follow-up 2026-12-30: remember expired and redeemed purchases

Approved by the user. The SDK keeps unredeemed purchases in its pending list, so every app start queried each expired purchase again over Tor.

- When the server reports a purchase as EXPIRED or REDEEMED, in either resumePending or invoice polling, save the SHA-256 hash of its purchase id in the existing keyValue store. All hashes live as one JSON list under a single key. Purchase ids are bearer credentials, so the raw ids are not saved.
- Later sessions skip purchases whose hash is saved. Status errors, including 404, still skip a purchase only for the current session. PENDING and PAID are unchanged.
- If the saved value is unreadable, start with an empty set.
- Clear storage deletes the database and these hashes; the next check then queries the SDK's pending purchases again.
