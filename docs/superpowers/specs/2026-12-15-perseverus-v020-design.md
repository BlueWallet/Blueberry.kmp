# Perseverus SDK v0.2.0 and the three leftovers — design

Status: approved by the boss on 2026-12-15, with the three open calls decided (see "Decisions recorded" below). Nothing in the repo is changed by this document. Branch feat/perseverus-sdk (PR #91), head 268d343.

## Decisions recorded (2026-12-15, [pt551u] "do nothing on all 3")

1. Do NOT add linux-aarch64. The desktop libs stay the four we had: linux-x86-64, win32-x86-64, darwin-aarch64, darwin-x86-64. (Decision 1, option B.)
2. CodeRabbit 4904357765 (symlinked ancestor of the proving key directory): no code change and no reply on the thread. (Decision 5d, option A, without the reply.)
3. Nothing is raised with the SDK devs about a static Windows CRT. The MSVC runtime dependency stays as a known, accepted risk.

## Goal

Move PR #91 from the Perseverus SDK pin 46e49f35 to release v0.2.0 (tag commit 9d2373e, published 2026-12-14T19:18Z) and fix three leftover review findings in the same pass. Keep the change small.

## What was verified (and what the devs claimed that was not true)

Everything below was checked against the downloaded release assets in a scratch dir and the upstream source at the tag, not against the release notes.

Confirmed:
- SHA256SUMS matches all 7 files it lists, and the GitHub asset digests match too.
- pk.bin is byte-identical to ours (4,394,320 bytes, 2f59e8bd…2483). No resource change is needed.
- The .kt bindings are identical in the android zip, the jvm zip and the standalone asset. The API change is purely additive: only new *_async FFI functions. Contract version is 26. The bindings now import kotlinx.coroutines, which :perseverus already depends on.
- The new linux-x86-64 .so loads on this box (ctypes), reports contract version 26, min_decoys_per_input = 4, and exports the new *_async symbols. Max glibc symbol version is 2.34, same as the libs we commit today.
- Android arm64-v8a and x86_64 are stripped and have PT_LOAD align 0x4000 (16 KB). linux-aarch64 has align 0x10000.
- The ELF/Mach-O/PE machine types are right for every file. The Rust 1.100.1 pin is real (release.yml). client-native is rlib-only upstream.
- checkTransport really runs 8 circuits at once (PARALLEL_CIRCUITS = 8, std::thread::scope; each tag's two requests stay sequential on its own thread).

Claims that are false or only partly true:
1. "Android libs linked for 16 KB pages": armeabi-v7a is NOT. Its PT_LOAD align is 0x1000. (The Play 16 KB rule is about 64-bit ABIs, so this is probably harmless, but the claim is wrong for 1 of 3 ABIs.)
2. "Every call has an async version": serverPubkey and minDecoysPerInput have none. They are trivial and never blocking, so it does not matter to us.
3. "Reproducible": only plausible for the Linux/Android libs. The Windows DLL is now MSVC-built, with a real PE timestamp (2026-12-14 19:14:50). Both dylibs carry absolute CI runner paths in their install names and are ad-hoc signed. Nobody can rebuild those byte-for-byte on another machine, and the SHA256SUMS does not hash the inner libs, only the zips.
4. Not claimed, but new: the Windows DLL switched from a mingw build to MSVC. It needs VCRUNTIME140.dll, so desktop on a Windows machine without the Visual C++ runtime fails to load the library. GitHub's Windows runners have it, so CI will not catch this.
5. The old libs were unstripped (about 8 MB each); the new ones are 4–6 MB. Total committed binary size goes from about 39 MB to about 42 MB with the two added Mac libs (about 47 MB had linux-aarch64 been added too).

## Decision 1 — how the new libs and bindings enter the tree

Layout, no change in structure: Android libs to perseverus/prebuilt/jniLibs/<abi>/, desktop libs to perseverus/src/jvmMain/resources/<jna prefix>/, bindings to commonMain/kotlin/generated/..., pk.bin unchanged. New folders: darwin-aarch64, darwin-x86-64, linux-aarch64.

Which desktop libs to add:
- A. All five that upstream ships. Adds the two Mac libs plus linux-aarch64 for 5.5 MB.
- B. Add only the two Mac libs, skip linux-aarch64 (CHOSEN by the boss). The two Mac libs are what the macOS CI jobs and the three assumeFalse("the macOS libraries are not committed") guards were working around.
- C. Keep today's two desktop libs. Leaves macOS broken; rejected.

With B: delete the three macOS assumeFalse guards (PerseverusStatusTest x2, PerseverusStatusAndroidHostTest) and the "JNA skips folders that don't exist" note. The macOS and Windows jobs in test.yml run the JVM tests, so CI becomes the first real macOS/Windows load test. I cannot run those here. If the macOS jobs fail on loading, we put the guards back for that OS and report.

Verification of the files at commit time (all on this box): SHA-256 of every file against SHA256SUMS and the GitHub digests, ELF/Mach-O/PE machine type per file, PT_LOAD align >= 0x4000 for arm64-v8a and x86_64, and our own perseverus/SHA256SUMS regenerated.

Tests: extend the existing PrebuiltLibrariesTest table (25 lines) to cover the new folders (Mach-O cputype, linux-aarch64 e_machine 183, PE machine 0x8664). Add one assertion for 16 KB alignment on the two 64-bit Android libs. Not on armeabi-v7a (it would fail today, see false claim 1). Light, one small test.

## Decision 2 — what scripts/perseverus-regen.sh becomes

Facts that drive this: the box has no Rust; the release is assembled in upstream CI from three different OS runners (Linux, Windows MSVC, macOS); our script can only build Windows with mingw cross and macOS on a Mac. Rebuilding would not match the release for Windows and macOS anyway.

- A. Replace the build script with a fetch-and-verify script (recommended). About 30 lines: given the tag, download the android zip, jvm zip and SHA256SUMS from the release, check the zips against SHA-256 values pinned inside the script (so a swapped release asset fails), unpack into the tree, verify the new lib files, rewrite our SHA256SUMS. Bump the vendor/perseverus-sdk submodule to 9d2373e so the exact source of the shipped binaries stays in-tree. The script asserts the submodule HEAD equals the pinned commit. No Rust, no rustup, no Windows host build.
- B. Keep building from the submodule at the new pin, compare with the release. Needs a Rust 1.100.1 toolchain on three OSes and still cannot match Windows/macOS. Rejected as the primary path.
- C. A, plus a documented "to audit, run upstream scripts/release.sh at the tag on the same platform and compare" line in the script header. This is only a comment, no new code. I recommend A with this comment.

Trust note: the pinned hashes make the change reviewable in git, but they come from the same release; they protect against later tampering, not against a bad release. The only independent check is rebuilding Linux/Android with Rust 1.100.1 on a Rust box. The boss can ask for that as a one-off; I cannot do it here.

Leftover (a) (Glados LOW + the same CodeRabbit finding at line 61, the host cargo build relinking the stripped Windows DLL) disappears with A because the Windows build block is deleted. Both threads can be resolved with a pointer to the commit. If the boss picks B, a fix would be to build the host library into a second CARGO_TARGET_DIR.

## Decision 3 — coroutines and the Async API

- A. Leave runVendorLibraryStatus as it is (recommended). It wraps a plain status list (library load, proving-key extraction, file I/O) in Dispatchers.Default. None of those calls is an SDK async function, so the Async API cannot replace it.
- B. Rewrite the diagnostics around the async calls. More code, no benefit: diagnostics never calls connect/analyze.
- C. Use the async calls in a future analysis feature. That is where it pays off: the *Async versions run each call on a fresh SDK thread and return a suspend result. Cancelling the coroutine stops the wait, not the work (the call finishes in the background; analyzeInputs still caches paid grades). Out of scope here.

No new dependency is needed: kotlinx-coroutines-core is already in :perseverus commonMain. Risk to check at implementation: the generated file must compile in our Kotlin and opt-in settings (it imports DelicateCoroutinesApi and uses GlobalScope). We have no warnings-as-errors; the generated folder is excluded from ktlint and detekt.

## Decision 4 — EchaloteTransport under up to 8 concurrent send() calls

What I read (EchaloteTransport.kt, echalote Directory.kt and StreamFetch.kt):

What is already safe:
- All our shared state (tags, closing) is behind one kotlinx Mutex, and each send() runs its own runBlocking on the SDK's thread, so 8 threads work.
- A tag being closed while a new request for it begins is handled (begin waits on the closing deferred).
- echalote makes one dialer (own Tor connection and guard) per isolation tag, created under a mutex (getOrPut in isolatedExitDialer). HTTPS sessions are keyed (host, port, tag), with an opening de-duplication and a per-session io mutex. Different tags never share state; the same tag is serialized.

Real hazards:
1. Exit isolation across tags is not coordinated by echalote. Each tag's dialer picks its exit independently. This is not new and concurrency does not make it worse, but it also means two of the 8 tags can occasionally share an exit. This is the CodeRabbit/Glados exit-isolation question; the transport cannot fix it, only echalote could. The earlier live runs got 8 distinct exits in every run, so I would document it, not change code.
2. Load, not correctness. Before, 8 Tor connections were built one after another. Now 8 guard connections, TLS/ntor handshakes (done in Kotlin, which echalote's own comments say took 7–8 s on a slow device) and circuit builds happen at once. On a phone, per-request timeouts (SDK timeoutMs) could expire where sequential runs passed. This needs a measurement, not an argument.
3. DISPROVED under TDD (2026-12-15), no fix made: the claim that follows was wrong. A send interrupted mid-flight still runs its end() (runBlocking drains its event loop on exit), so the tag is released and idle-closed; a test that interrupted a stuck send passed on the unchanged code. The original claim: end() runs in a finally and uses a suspending lock. If the SDK thread is interrupted, the cancelled withLock throws and inFlight is never decremented, so that tag is never idle-closed (only close() would free it). Fix: wrap the bookkeeping in withContext(NonCancellable). Two lines.
4. Small: the idle close of other tags is paid by whichever request finishes first. It adds latency to that request but never blocks others. Leave it.
5. A same-tag concurrent case: two overlapping *Async calls share the "query" tag. echalote serializes them on one HTTPS session. Correct, just not parallel.

Approaches:
- A. Fix hazard 3 only, add one concurrency test with the fake fetch (8 threads, distinct tags and a shared tag: counts balance, closes happen once), and prove the real behaviour on real Tor (recommended).
- B. A, plus cap the transport to fewer parallel sends with a Semaphore. Would hide hazard 2 but defeats the SDK's parallelism, and adds code. Only if the measurement shows timeouts on devices.
- C. Do nothing. Rejected: the code has had no concurrent test and the SDK behaviour just changed.

The fake-fetch test only proves our bookkeeping. Tor behaviour is proven only on real Tor, per the standing rule:
- Desktop JVM: rerun PerseverusLiveTest (it already calls checkTransport(8) over echalote) 3 times at v0.2.0 and compare with runs 1–5 in /workspace/perseverus-live-evidence. Record Tor start-up time, total time, the number of distinct exits, and any failed circuit.
- Add one more real-Tor case to the same env-gated live test: two concurrent analyzeInputsAsync calls on the two known NOT_COVERED coins (free, no tokens), to exercise the SDK's own concurrency with the shared query tag and different filter tags.
- No tokens bought and no spending.

## Decision 5 — the leftovers

(a) Windows DLL relinked by the host build: moot with Decision 2A (see above).

(b) Bugbot: vendorBusy stays true if the check throws (ClickMeContent.kt, vendorBusy = true; scope.launch { vendorResult = runVendorLibraryStatus(); vendorBusy = false }).
- A. try { vendorResult = runVendorLibraryStatus() } finally { vendorBusy = false } inside the launch (recommended; also resets on cancellation).
- B. Catch Throwable and put the message in vendorResult. More code, hides cancellation.
Test: the flag lives in the composable, so no unit test; I would verify it on the emulator by checking the button returns to idle after a run. The existing runVendorLibraryStatus tests stay.

(c) CodeRabbit: concurrent desktop ensureProvingKey runs share the fixed pk.bin.tmp name.
- A. A process-wide lock around the extraction: a private lock object and synchronized around the write path (recommended; 3 lines, matches the minimal-code rule, and fixes the race without changing the file protocol). Does not help two separate app processes; the desktop app is single-instance in practice.
- B. A unique temp file per call (File.createTempFile in the directory) and rename. Covers two processes, but on Windows renameTo fails when the target exists, so the loser needs a "target is intact now" fallback, and failures leave stray temp files. More code.
- C. Both. Overkill.
Test: one jvmTest that calls ensureProvingKey from 8 threads on a temp dir and asserts all return, and the file is intact.

(d) Not on the list, but still open on the PR: CodeRabbit 4904357765 says ensureProvingKey rejects only a symlink final directory, so a symlinked ancestor (for example blueberry.data) passes. Options: A. leave it (it is a diagnostics-only path under the app's own working directory, Glados approved at 268d343); B. compare the absolute normalized path with the canonical path, which rejects any symlinked component but also rejects legitimate setups such as a symlinked home or /tmp on macOS (tests may need a canonical temp dir). DECIDED: A, with no code change and no reply on the thread.

## Decision 6 — device check afterwards

Only the runtime part needs a device; everything else is covered by build and unit tests. One Limrun emulator, one round, --detach, batched:
1. Install the debug APK, open the self-diagnostics, confirm the Perseverus line reports the library loaded with contract 26 and the proving key extracted, and that the button returns to idle (covers 1, 5b).
2. If Limrun offers an Android 15+ 16 KB page-size image, use it: that is the real test of the 16 KB claim for arm64-v8a. If not, the static PT_LOAD check stands and I say so. (x86_64 emulator images are 4 KB unless the image says otherwise.)
3. Nothing about concurrent Tor runs on the device: the app has no code path that calls checkTransport, so that needs a new debug hook. I propose not adding one; the concurrency load is measured on desktop (Decision 4). The device-load risk (hazard 2) stays flagged. If the boss wants it measured on a phone, that is a separate, small debug hook.
The emulator is not needed if only the script and test changes land; I would still run it once for the new libs because the Android libs change.

## What can and cannot be verified here

Can: all hashes, headers and alignments, the Linux x86-64 library loading and basic calls, Gradle build and unit tests (one Gradle run at a time), ktlint/detekt, real-Tor desktop runs.
Cannot: building Rust, rebuilding the release for reproducibility, loading the Mac and Windows libs (CI macOS/Windows jobs will), the MSVC runtime on a bare Windows machine, 16 KB page behaviour on a real device (maybe on an emulator image).

## Risks

1. The Windows DLL needs the VC++ runtime; users without it get a load failure on desktop. Accepted: the diagnostics already catch and show the load error. The boss decided not to raise a static CRT with the SDK devs.
2. Mac libs are untested until CI runs; guards come out in the same change.
3. 8 concurrent circuits on a weak phone may time out (hazard 2). Measured on desktop only.
4. Repo grows by about 8 MB of binaries in the working tree (more history per future bump); the pack stays small today (5.5 MB).
5. The release is trusted on its hashes only; the reproducibility claim is unverified for Windows/macOS.
6. Pinning SHA-256 inside the fetch script means each SDK bump needs a script edit. Intentional.

## Order of work after approval (not started)

1. Write the plan. 2. Fetch and verify the release, swap libs and bindings, bump the submodule, replace the script. 3. Extend PrebuiltLibrariesTest, remove the macOS guards. 4. Fix 5b, 5c, and the transport finally block, with their light tests. 5. Build and test (one Gradle run), ktlint/detekt, review-loop. 6. Real-Tor desktop runs. 7. One emulator round. 8. Report; no commit or push until told.
