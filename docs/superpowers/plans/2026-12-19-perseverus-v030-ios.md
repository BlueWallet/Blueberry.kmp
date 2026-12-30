# Perseverus SDK v0.3.0 and iOS KMP bindings: implementation plan

Spec: `docs/superpowers/specs/2026-12-19-perseverus-v030-ios-design.md`

## Constraints
- Work in `/workspace/blueberry-perseverus` on `feat/perseverus-sdk`.
- **Never git commit or git push.** Leave all changes uncommitted in the working tree.
- Use `JAVA_HOME=/home/box/jdk/current`.
- Follow strict TDD for the `close()` race fix and common `ProvingKey` verification.
- Do not use Limrun, do not call `buyTokens`, do not print secrets.

## Tasks

### Task 1: Glados `close()` race fix (strict TDD)
- [ ] Write a failing test in `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/EchaloteTransportTest.kt` reproducing the `close()` vs in-flight `send()` race (and testing concurrent/repeated `close()`).
- [ ] Run `:perseverus:jvmTest --tests '*EchaloteTransportTest*'` and confirm the new test FAILS on the current code.
- [ ] Update `perseverus/src/commonMain/kotlin/io/bluewallet/perseverus/EchaloteTransport.kt`:
  - Return `Tag` from `begin()` and pass it to `end()`.
  - Add `drained: CompletableDeferred<Unit>?` to `Tag`, completed when `inFlight == 0`.
  - Make `close()` close only `inFlight == 0` tags and await in-flight / closing tags in a loop.
  - Replace `System::currentTimeMillis` with `{ Clock.System.now().toEpochMilliseconds() }`.
- [ ] Re-run `:perseverus:jvmTest --tests '*EchaloteTransportTest*'` and confirm all tests PASS.

### Task 2: SDK v0.3.0 KMP bindings, submodule, fetch script, and hash pins
- [ ] Update `vendor/perseverus-sdk` checkout to `313eac5010bb5a9aa17f26153da4c9f80e8afae9` (do not commit).
- [ ] Update `scripts/perseverus-fetch.sh` for v0.3.0 (`android`, `jvm`, and `kmp` zips, pinned hashes from v0.3.0 `SHA256SUMS`, unpacking `prebuilt/kmp/` with `ios-arm64` and `ios-simulator-arm64`, verifying `shared/src/commonMain/composeResources/files/circuit-v11/pk.bin`, and regenerating `perseverus/SHA256SUMS`).
- [ ] Move `perseverus/src/commonMain/resources/circuit-v11/pk.bin` to `shared/src/commonMain/composeResources/files/circuit-v11/pk.bin`.
- [ ] Install the v0.3.0 files from the verified `/tmp/perseverus-v030` archives into `perseverus/` (removing `perseverus/src/commonMain/kotlin/generated/`) and generate `perseverus/SHA256SUMS`.
- [ ] Update `gradle/libs.versions.toml` (`kotlinx-atomicfu = "0.29.0"`, `androidx-annotation = "1.9.1"`), `gradle.properties` (`kotlin.mpp.enableCInteropCommonization=true`), `build.gradle.kts` (exclude `**/prebuilt/**` in ktlint), and `perseverus/build.gradle.kts` (iOS targets, cinterop, 4 KMP source dirs, atomicfu, androidx.annotation).

### Task 3: Common `ProvingKey` and shared Compose resource wiring (TDD)
- [ ] Update `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/ProvingKeyTest.kt` to test common `sha256Hex`, `isValidProvingKey`, and `verifyProvingKey` (NIST vectors + real `pk.bin` + corrupted/wrong-size inputs).
- [ ] Implement pure-common `perseverus/src/commonMain/kotlin/io/bluewallet/perseverus/ProvingKey.kt` (minimal SHA-256 + `isValidProvingKey` + `verifyProvingKey`, zero `java.*` imports).
- [ ] Update `perseverus/src/jvmTest/kotlin/io/bluewallet/perseverus/PerseverusLiveTest.kt` to read `../shared/src/commonMain/composeResources/files/circuit-v11/pk.bin` and verify it with `verifyProvingKey`.
- [ ] Add `shared/src/commonMain/kotlin/io/bluewallet/blueberry/PerseverusProvingKey.kt` with common `ensureProvingKey` using `Res.readBytes("files/circuit-v11/pk.bin")`, `verifyProvingKey`, `readFileBytesOrNull`, and `writeFileBytesAtomically`.
- [ ] Update `shared/build.gradle.kts` (move `project(":perseverus")` to `commonMain`), `PerseverusStatus.jvm.kt`, `PerseverusStatus.android.kt`, and `PerseverusStatus.ios.kt` (`minDecoysPerInput()`).
- [ ] Update `PrebuiltLibrariesTest.kt` if needed to also sanity-check the iOS static archives (`ios-arm64` and `ios-simulator-arm64`).

### Task 4: Review-loop & full verification
- [ ] Run full local verification: `:perseverus:compileCommonMainKotlinMetadata`, `:perseverus:jvmTest`, `:shared:jvmTest`, `:shared:testAndroidHostTest`, `ktlintCheck`, `detekt`.
- [ ] Run the `review-loop`: inspect `git diff` and all new/modified files (especially iOS Gradle, cinterop `.def`, library paths, Compose resource path, and `iosMain` Kotlin), fix any valid non-nitpick issues, and repeat until a clean review pass has zero major findings.
- [ ] Re-run full verification after any fixes and confirm `git status` shows uncommitted changes only (HEAD still `0b5852d`).
