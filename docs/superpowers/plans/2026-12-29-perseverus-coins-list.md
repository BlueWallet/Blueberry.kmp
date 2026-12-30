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

## Follow-up 2026-12-30: expanded report sheet and colored urgency pills

Work in `/workspace/blueberry-perseverus`. No commits, pushes or stashes.

- [x] **Red:** Update `urgency_labels_are_readable` in `shared/src/commonTest/kotlin/io/bluewallet/blueberry/CoinPrivacyTest.kt` to expect "Act now", "Act soon", "When convenient", "Looks good", "For info", and the unchanged unknown fallback "Later". Run `./gradlew :shared:jvmTest --tests io.bluewallet.blueberry.CoinPrivacyTest --no-daemon` and see the label assertions fail.
- [x] **Pills:** In `CoinPrivacy.kt`, map the five known values in `urgencyLabel` and keep the capitalized fallback. In `CoinSheetModel.kt`, add `Red`, `Amber` and `Green` to `SheetChipKind`. In `CoinSheetUi.kt`, give those kinds theme-aware colors while leaving existing kinds unchanged. In `CoinPrivacyUi.kt`, pass the matching kind to `SheetChipView`, only when the urgency is not blank.
- [x] **Sheet:** Add `startExpanded: Boolean = false` before `content` to `PlatformModalSheet` in `ui/PlatformSheet.kt` and to its Android, JVM and iOS actuals (defaults only on the expect), and to `MaterialModalSheet`. Pass `skipPartiallyExpanded = startExpanded` to `rememberModalBottomSheetState`. On iOS, when true, set `sheet.detents` to `listOf(UISheetPresentationControllerDetent.largeDetent())` and `sheet.selectedDetentIdentifier` to `UISheetPresentationControllerDetentIdentifierLarge`; otherwise keep the current medium and large detents.
- [x] Give the private `PrivacySheet` the same default-false flag and enable it only for "Privacy grade".
- [x] Run the focused test and see it pass. Run review-loop and fix valid findings.
- [x] Run `:shared:jvmTest :shared:testAndroidHostTest ktlintCheck detekt :androidApp:assembleDebug`, and check iOS compilation feasibility.
- [x] One Limrun emulator run with a temporary fake SDK: save screenshots to `/workspace/blueberry-perseverus-logs/sheet-pill/`, back up app data, delete the emulator, and remove every fake-SDK change.


## Follow-up 2026-12-30: Glados findings 2, 3 and 8

Work in /workspace/blueberry-perseverus. No commits, pushes or stashes. Do not touch findings 1, 4, 5, 6, 7.

- [x] **Red 2:** In CoinPrivacyTest, add a statusError to FakePrivacySdk. Test that a Network error while checking an earlier pending purchase shows a retryable message, opens no buy sheet, and that the next check redeems the paid purchase. Test that a status Server 404 is skipped and the check still grades. Run ./gradlew :shared:jvmTest --tests io.bluewallet.blueberry.CoinPrivacyTest --no-daemon and see the Network test fail.
- [x] **Green 2:** In CoinPrivacy.kt, surface only Network, 429 and 5xx status errors with a plain range check, show them with Retry, and skip other status errors for this run.
- [x] **3:** In PerseverusClient.kt, hold one process-wide mutex for the lifetime of an SDK instance, releasing it if any part of connect fails. Run blocking SDK calls and connect in a detached scope so a cancelled caller does not continue past them. Wait for calls in flight before releasing the mutex, and make a second close() return early. Restore CoinPrivacy's private fields.
- [x] **Test 3:** In PerseverusLifetimeTest, test that a cancelled caller does not continue after an in-flight call and that the call still finishes.
- [x] **8:** Add :perseverus:jvmTest to the jvm job in .github/workflows/test.yml.
- [x] Run review-loop and fix valid findings.
- [x] Run :perseverus:jvmTest :shared:jvmTest :shared:testAndroidHostTest ktlintCheck detekt :androidApp:assembleDebug :shared:compileCommonMainKotlinMetadata :shared:compileKotlinIosSimulatorArm64.

## Follow-up 2026-12-30: remember expired and redeemed purchases

No commits or pushes.

- [x] **Red:** Add tests to shared/src/commonTest/kotlin/io/bluewallet/blueberry/CoinPrivacyTest.kt: a second CoinPrivacy on the same store doesn't query an expired or redeemed purchase, including one that expired during invoice polling; the raw ids aren't stored; a 404 is rechecked after a restart. Run ./gradlew :shared:jvmTest --tests io.bluewallet.blueberry.CoinPrivacyTest --no-daemon and see them fail.
- [x] **Green:** In CoinPrivacy.kt, persist SHA-256 hashes of EXPIRED and REDEEMED purchases under one keyValue key in both paths, skip saved hashes in resumePending, and fall back to an empty set if the saved value is unreadable.
- [x] Run the focused tests, then review-loop, fixing valid findings.
- [x] Run :shared:jvmTest, ktlintCheck and detekt.
