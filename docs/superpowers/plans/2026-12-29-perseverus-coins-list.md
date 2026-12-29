# Perseverus coins list Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Grade coins with Perseverus from the coins list and buy tokens over Lightning.

**Architecture:** `CoinPrivacy` is a state holder owned by `PeersRuntime`. It talks to a small `PrivacySdk` interface, whose real implementation wraps the Perseverus SDK. Composables in `CoinPrivacyUi.kt` render its state.

**Tech Stack:** Kotlin Multiplatform, Compose Multiplatform, kotlinx.serialization, Perseverus SDK v0.3.0.

## Global Constraints

- Spec: `docs/superpowers/specs/2026-12-29-perseverus-coins-list-design.md`
- Work in `/workspace/blueberry-perseverus` on `feat/perseverus-sdk`. Never commit or push.
- `JAVA_HOME=/home/box/jdk/current`, `ANDROID_HOME=/home/box/Android/Sdk`, one Gradle run at a time.
- Never call `buyTokens` or `redeem` against the real server.
- 8 decoys per input. Persist nothing about plan availability.

---

### Task 1: State logic (TDD)

**Files:**
- Create: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/CoinPrivacy.kt`
- Test: `shared/src/commonTest/kotlin/io/bluewallet/blueberry/CoinPrivacyTest.kt`

**Interfaces:**
- Produces: `PrivacySdk`, `SavedPrivacyReport`, `CoinPrivacy` with `open(coins)`, `check(coins)`, `buy(plan)`, `closeBuy()`, `close()`.

- [x] **Step 1: Write the failing tests** against a `FakePrivacySdk` and a map-backed `KeyValueRepository`:
```kotlin
// selection skips unconfirmed and graded coins
privacy.check(listOf(coin("a:0", 900_000), coin("b:1", 0), coin("c:2", 900_001)))
assertEquals(listOf("a"), sdk.analyzed.single().map { it.txid })
assertEquals(AnalyzeOptions(8u, 950_000u), sdk.options)
// saved reports load in a new holder without an SDK call
// InsufficientTokens opens the buy sheet
// plan_unavailable shows "Dev isn't available right now", writes nothing, and Dev is offered again
// PAID -> redeem -> balance refreshed -> sheet closed -> check re-run
// open() redeems paid pending purchases; EXPIRED returns to the plan list; Network is retryable
```
- [x] **Step 2: Run** `./gradlew :shared:jvmTest --tests '*CoinPrivacyTest*'` against stubs. Expected: FAIL.
- [x] **Step 3: Implement** `CoinPrivacy` with `@Serializable SavedPrivacyReport` stored under `perseverus_report:<outpoint>`.
- [x] **Step 4: Re-run** the same command. Expected: PASS.

### Task 2: SDK wiring

**Files:**
- Create: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/PerseverusClient.kt`
- Modify: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/PeersRuntime.kt`, `shared/src/commonMain/kotlin/io/bluewallet/blueberry/App.kt`

- [x] Add `PERSEVERUS_ENDPOINT`, `perseverusDataDir(databasePath)` and a `PrivacySdk` over `connectAsync(Config(...))` with `EchaloteTransport` and `ensureProvingKey`.
- [x] Give `PeersRuntime` an optional data dir and a lazy `coinPrivacy`, closed in `stopLocked()`. Pass the dir from `App`.

### Task 3: UI

**Files:**
- Create: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/CoinPrivacyUi.kt`
- Modify: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/CoinsScreen.kt`, `shared/src/commonMain/kotlin/io/bluewallet/blueberry/CoinControlList.kt`

- [x] `CoinPrivacyControls`: `PillButton` with the balance, spinner, message and Retry.
- [x] Optional badge slot on `CoinGroupSection`/`CoinControlRow`, used only by `CoinsScreen`.
- [x] `CoinPrivacySheets`: report sheet and buy sheet on `PlatformModalSheet`, reusing `ScannableQr`, `LocalClipboardManager` and `LocalUriHandler`.

### Task 4: Emulator, review and verification

- [x] Build one debug APK with a temporary fake SDK, check it on one Limrun emulator, then remove the fake.
- [x] Review loop until a pass has no major findings.
- [x] Run `./gradlew :perseverus:compileCommonMainKotlinMetadata :perseverus:jvmTest :shared:jvmTest :shared:testAndroidHostTest ktlintCheck detekt --no-daemon` and `:androidApp:assembleDebug`.

## Follow-up 2026-12-29: urgency and confidence in the report sheet

- [x] Write failing tests in `CoinPrivacyTest`: a saved report keeps each finding's confidence, old JSON without `confidence` still loads, and `urgencyLabel` maps the SDK values.
- [x] Add `confidence: String? = null` to `SavedFinding`, map `it.confidence` in `savedReport`, add `urgencyLabel`.
- [x] `ReportBody` in `CoinPrivacyUi.kt`: urgency pill above the headline, confidence after the severity.
- [x] Review loop, then `:shared:jvmTest :shared:testAndroidHostTest :shared:compileCommonMainKotlinMetadata ktlintCheck detekt :androidApp:assembleDebug`.
- [x] One Limrun emulator run with a temporary fake SDK; screenshot `10-findings-urgency-confidence.png`; check which process logs the FORTIFY mutex lines.

## Follow-up 2026-12-29: lazy connect

- [x] Failing test in `CoinPrivacyTest`: `load()` makes zero connects and zero SDK calls; the first `check` connects, resumes pending purchases, then analyses, and sets the balance. Turn `opening_redeems_paid_pending_purchases` into this.
- [x] Remove `open()` from `CoinPrivacy` and its `LaunchedEffect` in `CoinsScreen`; resume pending once before the first analysis in `runCheck`.
- [x] Review loop, then `:shared:jvmTest :shared:testAndroidHostTest :shared:compileCommonMainKotlinMetadata ktlintCheck detekt :androidApp:assembleDebug`. No emulator run.
