# Perseverus review fixes and the Android proving key

Date: 2026-12-13
Status: approved by the user's "do 1,2,3" (obvious minimal approaches chosen without further questions)
Branch: `feat/perseverus-sdk` (PR #91). Follows `2026-12-12-perseverus-echalote-transport-design.md`.

## Goal

Fix the four Glados findings that were deferred on #91, and bundle `pk.bin` on Android with the same `ensureProvingKey` as desktop.

## Fixes

1. **Diagnostics block the UI thread** (`ClickMeContent.kt`). The first press loads the ~8 MB native library on the UI thread. Add `suspend fun runVendorLibraryStatus(status = ::vendorLibraryStatus)` that runs on `Dispatchers.Default`, and use it from the row the way the Tor row works: a busy flag, a "Running…" button label, and no second run while busy.
   Test (jvmTest): the status block runs on a `DefaultDispatcher` thread, not the caller's.
2. **Tests fail on macOS** (`VendorLibrariesTest`, `SharedLogicDesktopTest`). The darwin libraries are not committed (they need a Mac), so the Perseverus line is an error on macOS. Both tests keep checking the other seven units: they compare `vendorLibraryStatus()` with the `perseverus:` line removed. A new jvmTest still requires `checkPerseverus()` to load the bundled library on every OS except macOS, so Linux and Windows keep their coverage.
3. **Android host test loads the desktop library** (`shared/build.gradle.kts`). A host JVM cannot load the arm images, so the host test cannot prove them. Two cheap guards instead: the `onVariants` block fails the build when `variant.sources.jniLibs` is null (today the `?.` silently skips the ABIs), and a `:perseverus` jvmTest reads the ELF header of each `prebuilt/jniLibs/<abi>/libperseverus_sdk.so` and checks the machine type (arm64-v8a 183, armeabi-v7a 40, x86_64 62). The real load is checked in the emulator (x86_64).
4. **`perseverus-regen.sh windows`** strips the DLL, skips the binding generator, and still rewrites `SHA256SUMS`. Fix: for `windows`, build the host library of the same pin, generate bindings from it, and exit with an error when they differ from the committed bindings, before any checksum is written. Other platforms are unchanged. The script also hashes `src/commonMain/resources/*` so `pk.bin` stays in `SHA256SUMS` (it would otherwise be dropped on the next regen).

## Android proving key

- Move `pk.bin` to `perseverus/src/commonMain/resources/circuit-v11/pk.bin`, so both targets package it (jvm jar resource, Android APK java resource). Move `ProvingKey.kt` to `commonMain` unchanged: it only uses `java.*`, like the generated bindings already do. `ProvingKeyTest` stays in jvmTest.
- Wire it into the diagnostics so that every run proves the key is bundled intact and can be extracted: `checkPerseverus()` (android and jvm) calls `minDecoysPerInput()` and then `ensureProvingKey(<java.io.tmpdir>/perseverus)`. On Android `java.io.tmpdir` is the app cache directory, which is not backed up and can be re-created, so a re-extraction after eviction is fine. A pass still shows only "OK". This is the one addition beyond the four findings; it is what makes "extracted and verified on Android" observable on a device.

## Out of scope

Wiring the transport into app flows, the real `dataDir`/key location for Android (noBackupFilesDir) when those flows exist, darwin libraries, any token or purchase call.

## Verification

Unit tests, `ktlintCheck`, `detekt`, `:shared:jvmTest`, `:shared:testAndroidHostTest`, `:perseverus:jvmTest`, `:androidApp:assembleDebug`. One Limrun emulator: press the diagnostics row, check the UI stays responsive and the row ends in OK (which includes the key extract and SHA-256 check); confirm `pk.bin` is in the APK with the expected hash; report the APK size change from 41,766,001 bytes (before).
