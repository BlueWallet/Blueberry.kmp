# Perseverus SDK v0.3.0 and iOS KMP bindings: design

Date: 2026-12-19
Branch: `feat/perseverus-sdk` (PR #91, local worktree `/workspace/blueberry-perseverus`, HEAD `0b5852d`)

## Goal

Move PR #91 from Perseverus SDK v0.2.0 (`9d2373e`, UniFFI 0.28, JVM/Android only) to v0.3.0 (`313eac5`, UniFFI 0.29.4, KMP bindings for JVM, Android, and iOS via Kotlin/Native cinterop), move `pk.bin` to shared Compose Multiplatform resources with common SHA-256 verification, make `EchaloteTransport` commonMain-safe on iOS, fix Glados's `close()` race finding (`discussion_r4935112147`), and wire iOS in `:shared`.

## Decisions

1. **SDK v0.3.0 KMP layout in `:perseverus`**:
   - Unpack `perseverus-sdk-kmp-v0.3.0.zip` into `perseverus/prebuilt/kmp/`:
     - `kotlin/{commonMain,jvmMain,androidMain,nativeMain}/com/btcmedusa/perseverus/perseverus_sdk.*.kt`
     - `cinterop/perseverus_sdk.def` and `cinterop/headers/perseverus_sdk.h`
     - `ios/ios-arm64/libperseverus_sdk.a` and `ios/ios-simulator-arm64/libperseverus_sdk.a`
   - Remove the old single-file `perseverus/src/commonMain/kotlin/generated/com/btcmedusa/perseverus/perseverus_sdk.kt`.
   - Declare `iosArm64()` and `iosSimulatorArm64()` in `perseverus/build.gradle.kts` with cinterop package `perseverus_sdk.cinterop`.
     - Note on `iosX64`: neither `vendor/echalote.kmp` nor any Blueberry.kmp module declares `iosX64()` (all target `iosArm64` and `iosSimulatorArm64` only). Declaring `iosX64()` in `:perseverus` would fail dependency resolution against `libs.echalote`, and the SDK README notes `iosX64` is only needed when building for Intel simulators. Skipping `ios-x64/libperseverus_sdk.a` also avoids committing an unused 33 MB archive.
   - Add `kotlinx-atomicfu` (`0.29.0`) in `:perseverus` `commonMain` and `androidx-annotation` (`1.9.1`) in `:perseverus` `androidMain` (via `gradle/libs.versions.toml`).
   - Add `kotlin.mpp.enableCInteropCommonization=true` to `gradle.properties`.
   - Replace the Android `jniLibs` and desktop JNA libraries with the v0.3.0 builds from `perseverus-sdk-android-v0.3.0.zip` and `perseverus-sdk-jvm-v0.3.0.zip` (same 4 desktop platforms: `linux-x86-64`, `win32-x86-64`, `darwin-aarch64`, `darwin-x86-64`; no `linux-aarch64`).

2. **Fetch script, hash pins & submodule**:
   - Update `scripts/perseverus-fetch.sh` to pin v0.3.0 (`313eac5010bb5a9aa17f26153da4c9f80e8afae9`) and all three release zips (`android`, `jvm`, `kmp`) with their `SHA256SUMS` hashes, verify `shared/src/commonMain/composeResources/files/circuit-v11/pk.bin`, unpack everything into `perseverus/`, and regenerate `perseverus/SHA256SUMS`.
   - Checkout `vendor/perseverus-sdk` at `313eac5010bb5a9aa17f26153da4c9f80e8afae9` (uncommitted).
   - No unit tests for the fetch script.

3. **Proving key (`pk.bin`) in Compose Multiplatform resources**:
   - Move `pk.bin` from `perseverus/src/commonMain/resources/circuit-v11/pk.bin` to `shared/src/commonMain/composeResources/files/circuit-v11/pk.bin` so Android, desktop JVM, and iOS all share one bundled copy via `Res.readBytes("files/circuit-v11/pk.bin")`.
   - Make `perseverus/src/commonMain/kotlin/io/bluewallet/perseverus/ProvingKey.kt` pure common Kotlin:
     - Remove `java.io.File`, `java.security.MessageDigest`, `synchronized`, and `getResourceAsStream`.
     - Keep `PROVING_KEY_SHA256`, `PROVING_KEY_SIZE`, `isValidProvingKey(bytes: ByteArray): Boolean`, `verifyProvingKey(bytes: ByteArray): ByteArray`, and a minimal common `sha256Hex(bytes: ByteArray): String` (pure Kotlin FIPS 180-4 SHA-256, avoiding adding `bitcoin-kmp`/`secp256k1` to `:perseverus`).
   - Add a small common helper `ensureProvingKey(dir: String, loadBundled: suspend () -> ByteArray = ...): String` in `shared/src/commonMain/kotlin/io/bluewallet/blueberry/PerseverusProvingKey.kt` that reuses `shared`'s existing KMP file helpers (`readFileBytesOrNull`, `writeFileBytesAtomically` from `boot/TorDirCache.*.kt`), `kotlinx.coroutines.sync.Mutex`, `Res.readBytes("files/circuit-v11/pk.bin")`, and `:perseverus`'s `isValidProvingKey` / `verifyProvingKey`.
   - Update `PerseverusLiveTest.kt` and `ProvingKeyTest.kt` in `perseverus/src/jvmTest` to test the common verification API and read `../shared/src/commonMain/composeResources/files/circuit-v11/pk.bin`.

4. **KMP clock in `EchaloteTransport.kt`**:
   - Replace `System::currentTimeMillis` with `{ Clock.System.now().toEpochMilliseconds() }` using `kotlin.time.Clock` (stdlib in Kotlin 2.4.10), keeping the injectable `nowMs: () -> Long` constructor parameter.

5. **Glados `close()` race fix (strict TDD)**:
   - First add a failing test in `EchaloteTransportTest.kt` reproducing `discussion_r4935112147`: `close()` runs while `send("a")` #1 is in flight; `send("a")` #2 starts on the same tag; #1 finishes and decrements #2's tag, allowing an idle sweep to close #2 while live (or driving `inFlight` negative and leaking the tag).
   - Fix `EchaloteTransport.kt`:
     - `begin(tag: String): Tag` returns the exact `Tag` object it incremented.
     - `end(tag: Tag)` decrements that exact `Tag` instance under `lock` and completes `tag.drained` when `inFlight` reaches `0`.
     - `close()` closes only tags with `inFlight == 0`, awaits any in-flight tag's `drained` deferred or any active `closing` deferred, and loops until both `tags` and `closing` are empty. No deadlock is possible because `send()` only awaits `closing` before incrementing `inFlight`, and `close()` never moves a tag with `inFlight > 0` into `closing`.

6. **iOS wiring in `:shared`**:
   - Add `implementation(project(":perseverus"))` to `shared` `commonMain` (replacing the separate `androidMain` and `jvmMain` entries now that `:perseverus` supports JVM, Android, and iOS).
   - Update `shared/src/iosMain/kotlin/io/bluewallet/blueberry/PerseverusStatus.ios.kt` to call `minDecoysPerInput()`, proving the static library links and executes via cinterop in `iosSimulatorArm64Test` and the iOS app.
   - Update `PerseverusStatus.jvm.kt` and `PerseverusStatus.android.kt` to call `minDecoysPerInput()` and `runBlocking { ensureProvingKey(...) }` backed by Compose resources.

7. **ktlint & detekt**:
   - Exclude `**/prebuilt/**` in root `build.gradle.kts`'s ktlint configuration (detekt already only scans `src/**/*.kt`), so the generated UniFFI KMP files under `perseverus/prebuilt/kmp/` are excluded without disabling ktlint on handwritten code.

## Verification

- All checks run locally on Linux with `JAVA_HOME=/home/box/jdk/current`:
  - `:perseverus:compileCommonMainKotlinMetadata` (proves `commonMain` has no JVM-only references)
  - `:perseverus:jvmTest`
  - `:shared:jvmTest`
  - `:shared:testAndroidHostTest`
  - `ktlintCheck`
  - `detekt`
- macOS CI (`test.yml` `iosSimulator` and `build.yml` `ios-simulator` / `e2e-ios-simulator`) will verify Kotlin/Native cinterop, static linking of `libperseverus_sdk.a`, and runtime `minDecoysPerInput()` on iOS for the first time.
