# Add the Perseverus SDK to Blueberry (Android and desktop) with a self-diagnostics check

Date: 2026-12-10
Status: revised after user feedback ("in 1 i need sdk called but i dont call about particulars, i only need to know if it failed, otherwise just show OK"), which replaces the always-shown Perseverus line from the approved design

## Goal

Add the Perseverus SDK (Rust + UniFFI 0.28, upstream https://github.com/vazertuche105/perseverus-sdk) to the codebase so it builds into the Android and desktop apps, and add one Perseverus check to "Run self-diagnostics" that proves the native library loads and the Kotlin-to-Rust bridge works. The check behaves like the existing checks: if it passes, the diagnostics still show just "OK"; only a failure adds a `perseverus: <message>` line.

The diagnostics call is the free function `minDecoysPerInput()` (`sdk/src/lib.rs:50-53` at `46e49f3`, `#[uniffi::export] pub fn min_decoys_per_input() -> u32`, returns `MIN_DECOYS_PER_INPUT` = 4). It does no network, no tokens and keeps no state.

## Non-goals

- Any network call, `Perseverus.connect`, the Tor transport over echalote, tokens and purchases.
- Bundling `pk.bin` (the proving key). It is only needed by `connect`.
- Any change to the diagnostics output on success. Success still shows just "OK".
- iOS linking. The iOS check is a no-op that passes.
- Tests for the regen script (the user's rule for infra scripts).

## Decisions

1. **Prebuilt libraries and bindings are committed.** Normal Gradle builds and CI never run Rust.
2. **Source for rebuilding.** `vendor/perseverus-sdk` is a git submodule of the **upstream** repo `https://github.com/vazertuche105/perseverus-sdk`, pinned at `46e49f35eacb676d07f959ecfb6b1f8240083111` (`46e49f3`). It is not pulled in with `includeVendorBuild`. Gradle never builds it; only the regen script uses it. CI checks out `submodules: recursive`, so it will clone this submodule too.
3. **Desktop prebuilts.** `linux-x86-64` and `win32-x86-64` are built on the box now. `darwin-aarch64` and `darwin-x86-64` are filled in later by the user running the regen script on his Mac. Until then, "Run self-diagnostics" on a Mac shows a `perseverus: <message>` error line (see Diagnostics output).
3. **Bindings package.** `sdk/uniffi.toml` sets `[bindings.kotlin] package_name = "com.btcmedusa.perseverus"`, `cdylib_name = "perseverus_sdk"`. The generated file is `com/btcmedusa/perseverus/perseverus_sdk.kt`, and the free function is `com.btcmedusa.perseverus.minDecoysPerInput(): UInt`.

## Architecture

### New module `:perseverus`

- KMP module with the `kotlinMultiplatform` and `com.android.kotlin.multiplatform.library` plugins, same as `storage`, with **android and jvm targets only** (no iOS targets). Added with `include(":perseverus")` in `settings.gradle.kts`.
- **Generated bindings:** because the module has no iOS target, its `commonMain` is compiled only for android and jvm. The generated Kotlin therefore goes in `perseverus/src/commonMain/kotlin/generated/com/btcmedusa/perseverus/perseverus_sdk.kt`. No extra intermediate source set is needed. The `generated` path segment matters: the root `build.gradle.kts` excludes `**/generated/**` from ktlint and detekt, so the generated file isn't linted.
- **Dependencies:** JNA 5.17.0, the version the SDK's building doc and Kotlin/JVM sample use. JVM gets `net.java.dev.jna:jna:5.17.0`; Android gets `net.java.dev.jna:jna:5.17.0@aar`. Added to `gradle/libs.versions.toml`.
- **Android binaries:** `perseverus/prebuilt/jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libperseverus_sdk.so`. They're wired into the Android variant with `androidComponents { onVariants { it.sources.jniLibs?.addStaticSourceDirectory("prebuilt/jniLibs") } }`, since the Android KMP library plugin packages jniLibs through the variant sources API.
- **Desktop binaries:** JNA looks for native libraries on the classpath under a platform folder.
  - `perseverus/src/jvmMain/resources/linux-x86-64/libperseverus_sdk.so`
  - `perseverus/src/jvmMain/resources/win32-x86-64/perseverus_sdk.dll`
  - later: `perseverus/src/jvmMain/resources/darwin-aarch64/libperseverus_sdk.dylib` and `.../darwin-x86-64/libperseverus_sdk.dylib`

  No `jna.library.path` is set.
- **Checksums:** one `perseverus/SHA256SUMS` lists every committed native library and the generated bindings file, with paths relative to `perseverus/`.
- **R8/ProGuard:** the SDK asks for keep rules for JNA and the bindings, but `androidApp` release has `isMinifyEnabled = false`, so no rules are added now.

### Hooking into `shared`

- `shared` depends on `project(":perseverus")` in `androidMain` and `jvmMain` only, never in `commonMain` or `iosMain`.
- New `internal expect fun checkPerseverus()` in `shared/src/commonMain/kotlin/io/bluewallet/blueberry/PerseverusStatus.kt`. It returns nothing; only a thrown error matters.
  - `PerseverusStatus.android.kt` and `PerseverusStatus.jvm.kt`: `actual` calls `minDecoysPerInput()` and discards the result. The value is not checked against 4.
  - `PerseverusStatus.ios.kt`: `actual` is an empty body. **The iOS check counts as a pass**, so iOS diagnostics still show "OK" even though the SDK is not linked on iOS.
  - File naming follows the existing `DatabasePath.{android,jvm,ios}.kt` pattern.

## Diagnostics output

How it works today (`VendorLibraryStatus.kt`): there are 7 checks (headers, bip324, bip157, bip158, echalote, storage, qr). Each goes through `vendorStatusLine(name) { ... }`, which returns `null` on success or `"$name: <message>"` on failure, and catches `Exception` only. `vendorLibraryStatus()` returns `listOf("ok")` when there are no errors, otherwise only the error lines. In `ClickMeContent.kt`, `SettingsActionRow` treats the result as passed when `result.firstOrNull() == "ok"`: it shows "OK" and the remaining lines in muted colour. Otherwise it shows every line in the danger colour.

Perseverus becomes a normal **8th check** with the same behaviour as the other 7: success adds nothing, so when everything passes the result is still `["ok"]` and the row shows "OK". A failure adds one line `perseverus: <message>`, in the same format as the others (`"$name: ${error.message ?: error.toString()}"`).

- **Catch `Throwable` for this check only.** A missing native library surfaces as `UnsatisfiedLinkError` (or `ExceptionInInitializerError` wrapping it), and both are `Error`s, not `Exception`s. The existing `vendorStatusLine` catches `Exception` only, so reusing it unchanged would crash the diagnostics when the library is missing (desktop macOS for now).
- **Minimal wrapper.** Add `internal fun perseverusStatusLine(block: () -> Unit = ::checkPerseverus): String?` in `VendorLibraryStatus.kt`. It is a copy of `vendorStatusLine("perseverus") { ... }` that catches `Throwable` instead of `Exception`, returns `null` on success and `"perseverus: ${error.message ?: error.toString()}"` on failure. `vendorLibraryStatus()` adds `perseverusStatusLine()` to its `listOfNotNull(...)`. The existing helper and the other 7 checks stay unchanged.
- The `block` default parameter is the test seam: a test passes a block that throws `UnsatisfiedLinkError`.
- Platforms:
  - Android, desktop Linux, desktop Windows: the check loads the library and calls `minDecoysPerInput()`; success adds nothing.
  - iOS: no-op, passes.
  - Desktop macOS until the user adds the macOS libraries: load failure, adds `perseverus: <message>`.

## Regen script

`scripts/perseverus-regen.sh <android|linux|windows|macos>`:

- Checks first that `vendor/perseverus-sdk` is checked out at `46e49f35eacb676d07f959ecfb6b1f8240083111` and has no local modifications. If not, it exits with an error and builds nothing.
- Builds from the submodule with the SDK's own steps (`docs/08-building.md`):
  - `android`: `scripts/build-android.sh` (cargo-ndk, release, the three ABIs), output copied to `perseverus/prebuilt/jniLibs/`.
  - `linux`: `cargo build --release -p perseverus-sdk --lib`, copied to `linux-x86-64/`.
  - `windows`: the same with `--target x86_64-pc-windows-gnu` (mingw-w64 cross toolchain), giving `perseverus_sdk.dll` in `win32-x86-64/`.
  - `macos` (run on the user's Mac): builds `aarch64-apple-darwin` and `x86_64-apple-darwin`, copied to `darwin-aarch64/` and `darwin-x86-64/`.
- Regenerates the Kotlin bindings with the SDK's `uniffi-bindgen` (`cargo run -p perseverus-sdk --features bindgen --bin uniffi-bindgen -- generate --library <lib> --language kotlin`) and copies them to the `generated` path above. Bindings and libraries must come from the same commit; a mismatch fails at load time with a UniFFI checksum error.
- Refreshes `perseverus/SHA256SUMS`.

## Testing

TDD, real native library, no mocks.

1. **Desktop success and existing tests:** `VendorLibrariesTest` (commonTest) and `SharedLogicDesktopTest` (jvmTest) already assert `listOf("ok")`. **The earlier relaxation is no longer needed**: with Perseverus as a normal check, success adds nothing on every platform, and iOS passes as a no-op. Both tests stay unchanged.
2. **Load failure:** `perseverusStatusLine { throw UnsatisfiedLinkError("no perseverus_sdk in java.library.path") }` equals `"perseverus: no perseverus_sdk in java.library.path"`. Since `vendorLibraryStatus()` puts this helper's result into its `listOfNotNull(...)`, a Perseverus load failure with the other checks passing yields exactly `["perseverus: no perseverus_sdk in java.library.path"]`, shown in the danger colour. No native library is removed.
3. **Builds must pass:** `./gradlew :androidApp:assembleDebug`, `:desktopApp:packageDeb`, `:shared:jvmTest`, `:shared:testAndroidHostTest`, plus `ktlintCheck` and `detekt`. Check with `unzip -l` that the debug APK contains `lib/arm64-v8a/libperseverus_sdk.so`, `lib/armeabi-v7a/libperseverus_sdk.so` and `lib/x86_64/libperseverus_sdk.so`.
4. **Runtime (changes runtime behaviour, so one Limrun round):**
   - Android: install the debug APK on one Limrun emulator, tap "Run self-diagnostics", take a screenshot of the app window only, then pull the app's wallet data (`files/`, including `blueberry.sqlite`) to `/workspace/restore-test/` with `chmod 600`, and delete the emulator.
   - Desktop: launch the Linux build on the box and screenshot the same row.
5. **Reproducibility:** run the regen script twice for android and linux and compare `SHA256SUMS`. If the builds aren't byte-for-byte reproducible, report that plainly rather than hiding it.

## Risks and open points

- **Android host test.** `:shared:testAndroidHostTest` runs on the host JVM. The committed Android `.so` files target bionic, and the Android JNA `@aar` differs from desktop JNA, so the Perseverus check may fail to load there. If it does, the result gets a `perseverus: <message>` line and the unchanged `VendorLibrariesTest` fails in that task. Implementation must confirm which happens; if it fails, the fix is decided then (for example making the Linux library visible to the host test) rather than relaxing the test now.
- **Blocking API.** The SDK at `46e49f3` has no async API; its calls block the calling thread. Irrelevant for `minDecoysPerInput()`, which is a constant return, but it matters for later analysis calls.
- **Size.** The SDK doc says the library is "a few MB per ABI in release mode". Nothing has been built yet, so the real size per ABI and the growth of the APK, DEB and MSI are to be measured during implementation.
- **16 KB page size.** Android 15+ devices can use 16 KB memory pages, which need 16 KB-aligned native libraries. Whether the SDK's Android build aligns them is to be checked on the built `.so` files.
- **Submodule trust.** Upstream is a new vendor. The pinned commit makes the source we rebuild from fixed, and `SHA256SUMS` ties the committed binaries to it.
