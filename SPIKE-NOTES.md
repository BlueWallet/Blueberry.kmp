# Perseverus iOS spike notes (uncommitted)

Worktree: /workspace/blueberry-perseverus-ios-spike
Branch: spike/perseverus-ios (from feat/perseverus-sdk @ 45a9700)
Nothing pushed. Never committed.

## Verdict: moderate (not a breeze, not hard)

Wiring iOS ourselves is doable. The Rust staticlib builds on this Linux box. Gobley 0.2.0 generates full KMP bindings for UniFFI 0.28.3 (including PerseverusTransport callbacks). JVM smoke test of those bindings passed (`minDecoysPerInput=4`). Kotlin/Native cinterop + iOS link cannot be finished on Linux; that step needs a Mac or the repo's existing macOS CI runners.

## What worked

1. Cross-compile from Linux to aarch64-apple-ios, aarch64-apple-ios-sim, x86_64-apple-ios as staticlib (~38 MB each unstripped).
   - Stub sysroot and fake linker copied to spike-ios-sysroot/ in this worktree. Env used: SDKROOT=<stub>, CC_<target>=~/.konan/.../llvm-21.../bin/clang, AR_<target>=llvm-ar, CARGO_TARGET_<TARGET>_LINKER=<stub>/fake-link.sh, then `cargo rustc --release --locked -p perseverus-sdk --lib --crate-type staticlib --target <t>` (~40 s per target after the first).
   - Needs: Konan's clang (or any clang), stub Apple sysroot with TargetConditionals.h + a few C headers (ring only needs those), and a fake linker for the unused client-native cdylib byproduct.
   - Blocked first by missing clang/xcrun, then TargetConditionals.h, then assert.h, then host `cc` not understanding `-target`.

2. Gobley-uniffi-bindgen 0.2.0 (targets UniFFI 0.28.3, matches the SDK's Cargo.lock) generated:
   - commonMain / jvmMain / androidMain / nativeMain Kotlin
   - nativeInterop header used via cinterop package `perseverus_sdk.cinterop`
   - Includes `PerseverusTransport` callback interface with `staticCFunction` VTable on native.

3. Dropped Gobley bindings into `:perseverus`, added android annotation dependency, compiled Android + JVM, and ran a throwaway JVM test that loaded the existing linux .so and returned 4.

4. Two remapped Linux builds of the iOS-sim .a produced identical SHA-256.

## What was blocked on Linux

1. Kotlin/Native cinterop for iOS targets: Gradle says "cross compilation to target iosSimulatorArm64 has been disabled because it contains cinterops ... which cannot be processed on host linux_x64". Manual `cinterop -target ios_simulator_arm64` fails with `Key ios_simulator_arm64 is missing in the map` (Linux Kotlin/Native prebuilt has no Apple platforms).
2. Final framework link into Shared / Xcode needs macOS + Xcode (existing `embedAndSignAppleFrameworkForXcode` path).
3. Without a real Apple SDK, the .a has `sdk n/a` in LC_BUILD_VERSION; should rebuild on a Mac/CI with real SDKROOT for shipping.

## Recommended approach

Use Gobley 0.2.0 (not hand-written cinterop wrappers). It already covers Transport.Custom callbacks, which hand wrappers would make painful. Keep regenerating via an extended `scripts/perseverus-regen.sh` (add `ios` that builds the three .a files and runs gobley-uniffi-bindgen). Build the .a files either:
- on Linux with a cleaned-up Apple sysroot + clang (good enough for spike / CI of the Rust side), or
- on the existing macOS GitHub Actions runners (desktop-macos / ios-simulator jobs) with a real SDK — preferred for the committed binaries.

Do not ask the SDK makers for KMP/iOS support if we ship Gobley ourselves; still worth asking them for prebuilt XCFramework/Maven and the clearnet endpoint.

## Effort estimate

- Finish wiring on a Mac (cinterop, link Shared, run one simulator call): ~0.5–1 day.
- Extend regen script + commit prebuilt .a + Gobley sources + CI job to rebuild iOS libs on macOS runners: ~1–2 days.
- Transport.Custom + echalote on iOS (using Gobley-generated interface): ~0.5–1 day on top of existing Android/JVM work.
- Hand-written ABI wrappers for the full API: days, and fragile; skip.

## Binary size

| target | size |
| --- | --- |
| aarch64-apple-ios | ~39.7 MB .a |
| aarch64-apple-ios-sim | ~39.6 MB .a |
| x86_64-apple-ios | ~39.5 MB .a |
| android arm64 .so (for comparison) | ~8.3 MB |

Static .a is fat with archives; final linked app growth should be closer to the .so size after dead-strip, but measure on a Mac.

## Reliability concerns

1. UniFFI version lock: Gobley 0.2.0 ↔ UniFFI 0.28.3. Gobley 0.3.x already moved to 0.29.4; an SDK bump forces a Gobley bump (or a freeze).
2. Hand wrappers drift: only an issue if we reject Gobley; Gobley regenerates the whole surface including callbacks.
3. Transport.Custom callbacks: Gobley emits the VTable/`staticCFunction` path; still needs careful Cleaner / thread rules testing on device.
4. Apple SDK / deployment target: Linux-built .a has `sdk n/a`, minos 14.0; app targets 18.2. Prefer building the .a on macOS CI with the project SDK.
5. Path remapping: remapped rebuilds match digests, but ~66 absolute path strings remain (vs 704 without remap). They come from ring's C `__FILE__` strings; add `CFLAGS=-ffile-prefix-map=$HOME/.cargo=/cargo` (strip-debug doesn't change the size or remove them).
6. client-native cdylib byproduct: cargo still tries to emit it; we stubbed the linker. Cleaner fix is `crate-type = ["rlib"]` only on that crate for Apple targets, or `RUSTFLAGS` that skip it — ideally upstream.
7. Required Apple symbols (`_CCRandomGenerateBytes`, libSystem, etc.): will resolve on device/simulator; cannot verify from Linux.
8. Committing ~120 MB of three .a files (or one XCFramework) into the repo; same policy as the Android .so files already committed.
