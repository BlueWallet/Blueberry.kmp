# Glados round 2 on #91 (d89d0f8): design addendum

Three findings, one small commit each.

1. **HIGH, ProvingKey.kt.** Desktop diagnostics write the key to `java.io.tmpdir/perseverus` (`/tmp/perseverus`), which another local user can pre-create.
   - Desktop keeps the key in `blueberry.data/perseverus`, the data directory `desktopApp` `main` uses (relative to the working directory, like `main`).
   - Android keeps `java.io.tmpdir`, which is the app-private cache dir there, so the Android location does not change.
   - `ensureProvingKey` refuses a target directory that is a symlink, and fails when the directory cannot be created.
   - An existing `pk.bin` counts as intact only if it is not a symlink and its `length()` equals the bundled key size; only then is it read and hashed.
   - `pk.bin.tmp`: delete a stale one, refuse if it is still there as a symlink, then `createNewFile()` (fails if the path exists, and does not follow a symlink planted in between). No `java.nio.file` (minSdk 24).
   - A symlinked `pk.bin` is removed as a link before the rename, so its target is never written.
2. **MEDIUM, PerseverusStatusAndroidHostTest.** Add the `assumeFalse` macOS guard from `PerseverusStatusTest`; keep checking the Android tmpdir location.
3. **LOW, perseverus-regen.sh windows.** The Windows branch builds the stripped DLL into a temp file and copies it into `win32-x86-64` only after the bindings `cmp` succeeds, and always deletes the temp file.
