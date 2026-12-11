# Perseverus SDK integration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship the Perseverus SDK native library and its UniFFI Kotlin bindings in the Android and desktop apps, and add one silent-on-success Perseverus check to "Run self-diagnostics".

**Architecture:** A new `:perseverus` KMP module (android + jvm targets) holds the committed generated bindings, the committed prebuilt native libraries and JNA. `shared` depends on it from androidMain/jvmMain only and calls `minDecoysPerInput()` through an `expect fun checkPerseverus()`, wrapped by a Throwable-catching `perseverusStatusLine` that joins the existing `vendorLibraryStatus()` list. A regen script rebuilds binaries and bindings from a pinned upstream submodule.

**Tech Stack:** Kotlin Multiplatform, AGP 9.1 KMP Android library plugin, UniFFI 0.28 (Rust), JNA 5.17.0, cargo-ndk, NDK 28.2, mingw-w64.

Spec: `docs/superpowers/specs/2026-12-10-perseverus-sdk-design.md`

## Global Constraints

- Upstream: `https://github.com/vazertuche105/perseverus-sdk`, pinned at `46e49f35eacb676d07f959ecfb6b1f8240083111`, as submodule `vendor/perseverus-sdk`. Gradle never builds it.
- Bindings package `com.btcmedusa.perseverus`, library `perseverus_sdk`, file `perseverus/src/commonMain/kotlin/generated/com/btcmedusa/perseverus/perseverus_sdk.kt`.
- JNA `5.17.0`; `@aar` on Android, jar on JVM.
- Android ABIs: arm64-v8a, armeabi-v7a, x86_64 in `perseverus/prebuilt/jniLibs/<abi>/libperseverus_sdk.so`.
- Desktop: `perseverus/src/jvmMain/resources/{linux-x86-64/libperseverus_sdk.so,win32-x86-64/perseverus_sdk.dll}`; macOS (`darwin-aarch64`, `darwin-x86-64`) left for the user's Mac.
- `perseverus/SHA256SUMS` covers every native library and the bindings, paths relative to `perseverus/`.
- No tests and no CI workflow for the regen script.
- Success adds no diagnostics line; failure adds `perseverus: <message>`. iOS `checkPerseverus()` is an empty no-op.
- `VendorLibrariesTest` and `SharedLogicDesktopTest` stay unchanged.
- **Never git commit** (user rule). Every "Commit" step of the usual template is replaced by "leave uncommitted". No push, no PR.
- Minimal code, no extra abstractions.

## File Structure

- Create `.gitmodules` entry + `vendor/perseverus-sdk` (submodule).
- Create `scripts/perseverus-regen.sh` — rebuilds libraries + bindings + SHA256SUMS for one platform.
- Create `perseverus/build.gradle.kts` — module build.
- Create (generated, committed) `perseverus/src/commonMain/kotlin/generated/com/btcmedusa/perseverus/perseverus_sdk.kt`.
- Create (generated, committed) `perseverus/prebuilt/jniLibs/*/libperseverus_sdk.so`, `perseverus/src/jvmMain/resources/*/…`, `perseverus/SHA256SUMS`.
- Modify `settings.gradle.kts` (`include(":perseverus")`), `gradle/libs.versions.toml` (jna).
- Modify `shared/build.gradle.kts` (androidMain/jvmMain dep on `:perseverus`).
- Create `shared/src/{commonMain,androidMain,jvmMain,iosMain}/kotlin/io/bluewallet/blueberry/PerseverusStatus[.platform].kt`.
- Modify `shared/src/commonMain/kotlin/io/bluewallet/blueberry/VendorLibraryStatus.kt` (8th check + helper).
- Create `shared/src/commonTest/kotlin/io/bluewallet/blueberry/PerseverusStatusTest.kt` (load-failure test).
- Create `config/detekt/baselines/perseverus.xml` only if detekt requires a baseline file for the new module.

---

### Task 1: Submodule, regen script and prebuilt artefacts

**Files:** `.gitmodules`, `vendor/perseverus-sdk`, `scripts/perseverus-regen.sh`, `perseverus/prebuilt/**`, `perseverus/src/jvmMain/resources/**`, `perseverus/src/commonMain/kotlin/generated/**`, `perseverus/SHA256SUMS`

**Interfaces:** Produces the generated file declaring `fun minDecoysPerInput(): UInt` in package `com.btcmedusa.perseverus`, and the native libraries named above.

- [ ] **Step 1: Add the submodule at the pin**

```bash
git submodule add https://github.com/vazertuche105/perseverus-sdk vendor/perseverus-sdk
git -C vendor/perseverus-sdk checkout --detach 46e49f35eacb676d07f959ecfb6b1f8240083111
git add vendor/perseverus-sdk   # stages the gitlink at the pin; no commit
git submodule status vendor/perseverus-sdk   # expect " 46e49f3…"
```

- [ ] **Step 2: Write `scripts/perseverus-regen.sh`** (executable). It follows the SDK's `docs/08-building.md` steps but runs them itself instead of calling the SDK's `scripts/build-android.sh`, so that cargo's target dir stays outside the submodule (`build/perseverus-cargo`, git-ignored) and the submodule stays clean. Full content is the file in the repo; the contract is:
  - pin check: `git -C vendor/perseverus-sdk rev-parse HEAD` equals the pin and `status --porcelain` is empty, else exit 1 before building;
  - `android`: `cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o perseverus/prebuilt/jniLibs build --release --locked -p perseverus-sdk --lib` (needs `ANDROID_NDK_HOME`);
  - `linux`: `cargo build --release --locked -p perseverus-sdk --lib`, copy to `linux-x86-64/`;
  - `windows`: same with `--target x86_64-pc-windows-gnu` → `win32-x86-64/perseverus_sdk.dll`;
  - `macos`: `aarch64-apple-darwin` → `darwin-aarch64/`, `x86_64-apple-darwin` → `darwin-x86-64/`;
  - bindings: `cargo run --locked -p perseverus-sdk --features bindgen --bin uniffi-bindgen -- generate --library <built lib> --language kotlin --out-dir <tmp>`, copy `com/btcmedusa/perseverus/perseverus_sdk.kt` to the generated path;
  - rewrite `perseverus/SHA256SUMS` over every file under `prebuilt/`, `src/jvmMain/resources/`, `src/commonMain/kotlin/generated/` (sorted, `sha256sum` or `shasum -a 256` on macOS).

- [ ] **Step 3: Check the pin guard refuses a wrong commit**

```bash
git -C vendor/perseverus-sdk checkout -q HEAD~1 && scripts/perseverus-regen.sh linux; echo "exit=$?"   # expect error + exit=1
git -C vendor/perseverus-sdk checkout -q 46e49f35eacb676d07f959ecfb6b1f8240083111
```

- [ ] **Step 4: Build all box platforms**

```bash
export PATH=$HOME/.cargo/bin:$PATH ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/28.2.13676358
scripts/perseverus-regen.sh android && scripts/perseverus-regen.sh linux && scripts/perseverus-regen.sh windows
cat perseverus/SHA256SUMS   # expect 5 libraries + perseverus_sdk.kt
grep -n 'fun minDecoysPerInput' perseverus/src/commonMain/kotlin/generated/com/btcmedusa/perseverus/perseverus_sdk.kt
```

- [ ] **Step 5: Leave uncommitted.**

### Task 2: `:perseverus` Gradle module

**Files:** Create `perseverus/build.gradle.kts`; modify `settings.gradle.kts`, `gradle/libs.versions.toml`.

**Interfaces:** Consumes Task 1 artefacts. Produces Gradle project `:perseverus` exposing `com.btcmedusa.perseverus.minDecoysPerInput()` to android and jvm consumers.

- [ ] **Step 1: Version catalog** — add `jna = "5.17.0"` under `[versions]` and `jna = { module = "net.java.dev.jna:jna", version.ref = "jna" }` under `[libraries]`.

- [ ] **Step 2: settings** — add `include(":perseverus")` after `include(":storage")`.

- [ ] **Step 3: `perseverus/build.gradle.kts`**

```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
}

// Native libraries and bindings are prebuilt by scripts/perseverus-regen.sh; Gradle never runs Rust.
kotlin {
    jvm()
    android {
        namespace = "io.bluewallet.blueberry.perseverus"
        compileSdk { version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() } }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget = JvmTarget.JVM_11 }
    }
    sourceSets {
        androidMain.dependencies { implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar") }
        jvmMain.dependencies { implementation(libs.jna) }
    }
}

androidComponents {
    onVariants { it.sources.jniLibs?.addStaticSourceDirectory("prebuilt/jniLibs") }
}
```
(formatted per ktlint, mirroring `storage/build.gradle.kts`). If the shared `commonMain` metadata compilation cannot see JNA, add `compileOnly(libs.jna)` to commonMain — decide from the build error (systematic-debugging), not upfront.

- [ ] **Step 4: Build the module**

Run: `./gradlew :perseverus:compileKotlinJvm :perseverus:assembleAndroidMain` (or the module's android assemble task listed by `./gradlew :perseverus:tasks`). Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Leave uncommitted.**

### Task 3: Self-diagnostics check (TDD)

**Files:**
- Create: `shared/src/commonTest/kotlin/io/bluewallet/blueberry/PerseverusStatusTest.kt`
- Create: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/PerseverusStatus.kt`, `shared/src/androidMain/kotlin/io/bluewallet/blueberry/PerseverusStatus.android.kt`, `shared/src/jvmMain/kotlin/io/bluewallet/blueberry/PerseverusStatus.jvm.kt`, `shared/src/iosMain/kotlin/io/bluewallet/blueberry/PerseverusStatus.ios.kt`
- Modify: `shared/src/commonMain/kotlin/io/bluewallet/blueberry/VendorLibraryStatus.kt`, `shared/build.gradle.kts`

**Interfaces:** Consumes `com.btcmedusa.perseverus.minDecoysPerInput(): UInt`. Produces `internal expect fun checkPerseverus()` and `internal fun perseverusStatusLine(block: () -> Unit = ::checkPerseverus): String?`.

- [ ] **Step 1: Failing test**

```kotlin
package io.bluewallet.blueberry

import kotlin.test.Test
import kotlin.test.assertEquals

class PerseverusStatusTest {
    @Test
    fun perseverusStatusLine_reports_a_native_load_failure() {
        assertEquals(
            "perseverus: no perseverus_sdk in java.library.path",
            perseverusStatusLine { throw UnsatisfiedLinkError("no perseverus_sdk in java.library.path") },
        )
    }
}
```
`UnsatisfiedLinkError` is JVM-only, so the test lives in **jvmTest** (`shared/src/jvmTest/kotlin/io/bluewallet/blueberry/PerseverusStatusTest.kt`) rather than commonTest; iOS has no such type.

- [ ] **Step 2: Run, expect compile failure** — `./gradlew :shared:jvmTest --tests '*PerseverusStatusTest*'` → FAIL, `Unresolved reference 'perseverusStatusLine'`.

- [ ] **Step 3: Minimal implementation**

`PerseverusStatus.kt` (commonMain):
```kotlin
package io.bluewallet.blueberry

/** Loads the Perseverus native library and makes one trivial call; throws on failure. */
internal expect fun checkPerseverus()
```
`PerseverusStatus.android.kt` and `PerseverusStatus.jvm.kt`:
```kotlin
package io.bluewallet.blueberry

import com.btcmedusa.perseverus.minDecoysPerInput

internal actual fun checkPerseverus() {
    minDecoysPerInput()
}
```
`PerseverusStatus.ios.kt`:
```kotlin
package io.bluewallet.blueberry

// The SDK is not linked on iOS yet; the check passes.
internal actual fun checkPerseverus() {}
```
`VendorLibraryStatus.kt` — add `perseverusStatusLine(),` as the last entry of `listOfNotNull(...)`, and:
```kotlin
// Catches Throwable: a missing native library is an UnsatisfiedLinkError, not an Exception.
internal fun perseverusStatusLine(block: () -> Unit = ::checkPerseverus): String? =
    try {
        block()
        null
    } catch (error: Throwable) {
        "perseverus: ${error.message ?: error.toString()}"
    }
```
`shared/build.gradle.kts` — `implementation(project(":perseverus"))` in `androidMain.dependencies` and `jvmMain.dependencies`.

- [ ] **Step 4: Run** `./gradlew :shared:jvmTest` → all pass, including unchanged `VendorLibrariesTest` and `SharedLogicDesktopTest` (real Linux library loads).

- [ ] **Step 5: Android host test** — `./gradlew :shared:testAndroidHostTest`. If `vendorLibraryStatus_is_ok_when_every_unit_passes` fails because the host JVM cannot load the Android JNA/bionic library, apply the smallest fix: give `androidHostTest` the desktop JNA jar and the Linux library (e.g. `implementation(libs.jna)` plus the perseverus jvm resources dir on the host-test classpath). Do not edit the unchanged tests.

- [ ] **Step 6: Leave uncommitted.**

### Task 4: Full verification

- [ ] `./gradlew ktlintCheck detekt` → pass (generated path excluded).
- [ ] `./gradlew :androidApp:assembleDebug :desktopApp:packageDeb :shared:jvmTest :shared:testAndroidHostTest` → BUILD SUCCESSFUL.
- [ ] `unzip -l androidApp/build/outputs/apk/debug/*.apk | grep libperseverus_sdk` → 3 ABIs.
- [ ] 16 KB: `llvm-readelf -lW` LOAD alignment ≥ 0x4000 for each .so; `zipalign -c -P 16 -v 4 <apk>` OK for the .so entries.
- [ ] Sizes: `ls -l` of each library; APK and DEB size vs master.
- [ ] Reproducibility: copy SHA256SUMS, `rm -rf build/perseverus-cargo`, rerun android + linux + windows, `diff`.
- [ ] Desktop runtime: run the Linux app on display :7, tap "Run self-diagnostics", screenshot the window only → `/workspace/blueberry-perseverus-shots/`.
- [ ] Android runtime: one Limrun emulator; install APK, run self-diagnostics, screenshot app only, pull `files/` via run-as tar to `/workspace/restore-test/` (chmod 600), delete emulator.
- [ ] Code review loop, then finishing-a-development-branch up to the integrate/PR decision.

## Execution notes (2026-12-10)

- The regen script runs cargo-ndk itself (same steps as the SDK's build-android.sh) so cargo's target dir stays in build/perseverus-cargo, deletes the extra libperseverus_client_native.so cargo-ndk copies, passes --no-format to uniffi-bindgen (otherwise output depends on whether ktlint is installed), and links the Windows DLL with --no-insert-timestamp so builds are reproducible.
- Stripping with CARGO_PROFILE_RELEASE_STRIP was tried and dropped: uniffi-bindgen --library needs the symbol table. AGP strips the Android libraries when packaging.
- Host tests: the Android JNA aar has no host libjnidispatch and AGP drops .so files from host-test java resources, so androidHostTest adds the desktop JNA jar and testAndroidHostTest sets jna.library.path to the desktop library folders.
- androidApp excludes lib/armeabi, lib/mips and lib/mips64, which only the JNA aar ships.
- Review loop: the script also pins rustc 1.100.1 and remaps the checkout and cargo-home paths (the first builds embedded /home/box/... in panic strings, so another machine could not reproduce them). A linux build from a different checkout path and cargo home gave the identical library and bindings.
- Review loop: JNA aar is declared with the catalog version string (net.java.dev.jna:jna:<version>@aar) instead of relying on the dependency's toString.
- Review loop: the Windows DLL is linked with --strip-all (13.3 MB -> 8.5 MB). Its COFF symbol table held the build path and a per-build random temp dir, and the builds differed in that table. Because the generator needs symbols, the windows run does not regenerate the bindings (identical on every platform).
