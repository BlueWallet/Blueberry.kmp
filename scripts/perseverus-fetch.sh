#!/usr/bin/env bash
# Install the Perseverus SDK release v0.2.0 into perseverus/: Android and desktop native libraries and the Kotlin bindings.
#
#   scripts/perseverus-fetch.sh
#
# The release zips are checked against the SHA-256 values pinned below, so a changed asset fails. The pins come from the
# release's own SHA256SUMS, which only protects against later tampering, not against a bad release. The proving key
# (pk.bin) did not change in v0.2.0 and is only checked. To audit the Linux/Android libraries, run the SDK's
# scripts/release.sh at the tag with its pinned Rust toolchain and compare hashes; the Windows (MSVC) and macOS
# libraries are built on those platforms by the SDK's CI and are not byte-reproducible elsewhere.
# vendor/perseverus-sdk must be at the tag commit so the source of the shipped binaries is in the tree. Gradle never runs Rust.
set -euo pipefail
cd "$(dirname "$0")/.."

TAG=v0.2.0
PIN=9d2373efa14ab7463d5227c5928a93fc841521ab
ANDROID_ZIP=perseverus-sdk-android-$TAG.zip
ANDROID_SHA=15ba7b5d6b7d288a2522fe372a062c2903b509d2875c2896dceb894de5ff0f8a
JVM_ZIP=perseverus-sdk-jvm-$TAG.zip
JVM_SHA=638bc70217421c57c8550f400cfafa21735123409c1eaef551693099e3e97ed0
KT_SHA=3ccb0ad3320e89002f2b579f44c16ea9652f2c8deb5f8d16705b56e93d637bce
PK_SHA=2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483
BASE=https://github.com/vazertuche105/perseverus-sdk/releases/download/$TAG
SDK=vendor/perseverus-sdk
MOD=perseverus
RES=$MOD/src/jvmMain/resources
GEN=$MOD/src/commonMain/kotlin/generated/com/btcmedusa/perseverus
JNI=$MOD/prebuilt/jniLibs

sum() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
check() { [ "$(sum "$1")" = "$2" ] || { echo "error: $1 does not match its pinned SHA-256" >&2; exit 1; }; }

if [ "$(git -C "$SDK" rev-parse HEAD 2>/dev/null)" != "$PIN" ]; then
  echo "error: $SDK is not checked out at $PIN (run: git submodule update --init $SDK)" >&2
  exit 1
fi
check "$MOD/src/commonMain/resources/circuit-v11/pk.bin" "$PK_SHA"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# fetch <zip> <sha256>: download, verify, unpack into the temp dir.
fetch() {
  curl -fsSL -o "$tmp/$1" "$BASE/$1"
  check "$tmp/$1" "$2"
  unzip -q "$tmp/$1" -d "$tmp"
}
fetch "$ANDROID_ZIP" "$ANDROID_SHA"
fetch "$JVM_ZIP" "$JVM_SHA"
KT=kotlin/com/btcmedusa/perseverus/perseverus_sdk.kt
check "$tmp/android/$KT" "$KT_SHA"
check "$tmp/jvm/$KT" "$KT_SHA"

mkdir -p "$GEN"
cp "$tmp/android/$KT" "$GEN/"
for abi in arm64-v8a armeabi-v7a x86_64; do
  mkdir -p "$JNI/$abi"
  cp "$tmp/android/jniLibs/$abi/libperseverus_sdk.so" "$JNI/$abi/"
done
for dir in linux-x86-64 win32-x86-64 darwin-aarch64 darwin-x86-64; do
  mkdir -p "$RES/$dir"
  cp "$tmp"/jvm/jna/"$dir"/* "$RES/$dir/"
done

(cd "$MOD" && find prebuilt src -type f \( -path 'prebuilt/*' -o -path 'src/jvmMain/resources/*' -o -path 'src/commonMain/resources/*' -o -path 'src/commonMain/kotlin/generated/*' \) \
  | LC_ALL=C sort | while read -r f; do echo "$(sum "$f")  $f"; done) > "$MOD/SHA256SUMS"
echo "perseverus $TAG ready; see $MOD/SHA256SUMS"
