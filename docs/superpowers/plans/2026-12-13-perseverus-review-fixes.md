# Perseverus review fixes and Android proving key: plan

> For agentic workers: use superpowers:executing-plans. Spec: `docs/superpowers/specs/2026-12-13-perseverus-review-fixes-design.md`.

**Goal:** fix the 4 deferred Glados findings on #91 and bundle `pk.bin` on Android.
**Architecture:** small independent commits; commonMain resource for the key; diagnostics call `ensureProvingKey`.
**Rules:** TDD (test first, watch it fail), no mocks of Tor, minimal code, one commit per task, no force-push.

### Task 1: Diagnostics off the UI thread
- Test `shared/src/jvmTest/.../VendorLibraryStatusThreadTest.kt`: `runBlocking { runVendorLibraryStatus { Thread.currentThread().name } }`-style check that the block's thread name starts with `DefaultDispatcher`. Run: fails (unresolved).
- Add `runVendorLibraryStatus` in `VendorLibraryStatus.kt`; use it in `ClickMeContent.kt` with `busy`/button text, like the Tor row.

### Task 2: macOS-safe vendor tests
- Add `vendorStatusExceptPerseverus()` to commonTest (`VendorTestSupport.kt`) and use it in `VendorLibrariesTest` and `SharedLogicDesktopTest`.
- Add `PerseverusStatusTest.checkPerseverus_loads_the_bundled_library_off_macOS` (jvmTest, `assumeFalse` on macOS).

### Task 3: Android ABIs
- Test `perseverus/src/jvmTest/.../PrebuiltLibrariesTest.kt`: ELF `e_machine` per ABI. Show it fails when an ABI file is swapped, then restore.
- `perseverus/build.gradle.kts`: `requireNotNull(variant.sources.jniLibs)`.
- Remove the stale comment in `shared/build.gradle.kts` that says the host test covers the Android libraries, if present.

### Task 4: Windows regen
- `scripts/perseverus-regen.sh`: windows builds the host library, generates bindings to a temp dir, `cmp`s with the committed file, exits 1 on a difference; include `src/commonMain/resources/*` in the checksum `find`. No tests (infra script rule). Check with `bash -n` and a real run of the generate-and-compare part.

### Task 5: Android proving key
- Test: `ProvingKeyTest` already covers copy and repair; after moving the files it must still pass. Add to `PerseverusStatusTest`: `checkPerseverus` leaves an intact `pk.bin` under `java.io.tmpdir/perseverus` (fails first).
- Move `pk.bin` and `ProvingKey.kt` to commonMain; update `SHA256SUMS`; call `ensureProvingKey` from both `PerseverusStatus.{android,jvm}.kt`.
- Check the APK contains `circuit-v11/pk.bin` with SHA-256 `2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483`.

### Task 6: Verify and review
- `ktlintCheck detekt :perseverus:jvmTest :shared:jvmTest :shared:testAndroidHostTest :androidApp:assembleDebug`, one at a time.
- One Limrun emulator round (diagnostics row, UI responsive, OK result), pull `files/` to `/workspace/restore-test/` (chmod 600) before deleting it.
- review-loop, verification-before-completion, then push and re-request Glados review.
