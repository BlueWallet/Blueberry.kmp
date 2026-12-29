#!/usr/bin/env bash
# Install the Perseverus SDK release v0.3.0 into perseverus/: Android, desktop and iOS native libraries and the KMP Kotlin bindings.
#
#   scripts/perseverus-fetch.sh
#
# The release zips are checked against the SHA-256 values pinned below, so a changed asset fails. The pins come from the
# release's own SHA256SUMS, which only protects against later tampering, not against a bad release. The proving key
# (pk.bin) did not change in v0.3.0 and is only checked in shared's Compose Multiplatform resources. To audit the
# Linux/Android libraries, run the SDK's scripts/release.sh at the tag with its pinned Rust toolchain and compare hashes;
# the Windows (MSVC), macOS and iOS libraries are built on those platforms by the SDK's CI and are not byte-reproducible
# elsewhere. vendor/perseverus-sdk must be at the tag commit so the source of the shipped binaries is in the tree.
# Gradle never runs Rust.
set -euo pipefail
cd "$(dirname "$0")/.."

TAG=v0.3.0
PIN=313eac5010bb5a9aa17f26153da4c9f80e8afae9
ANDROID_ZIP=perseverus-sdk-android-$TAG.zip
ANDROID_SHA=4aefab8876a91f2a60a920c148e472048896d82a380df5b3975d98a5d566f2b8
JVM_ZIP=perseverus-sdk-jvm-$TAG.zip
JVM_SHA=1e591808542062c55d3d7c817bf3dacc160c9daa26bc4480e21cb95da54a6605
KMP_ZIP=perseverus-sdk-kmp-$TAG.zip
KMP_SHA=1befc434338d7af038844d719cf676a24413ad9c1314f0892cbada21327bc66e
PK_PATH=shared/src/commonMain/composeResources/files/circuit-v11/pk.bin
PK_SHA=2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483
BASE=https://github.com/vazertuche105/perseverus-sdk/releases/download/$TAG
SDK=vendor/perseverus-sdk
MOD=perseverus
RES=$MOD/src/jvmMain/resources
KMP=$MOD/prebuilt/kmp
JNI=$MOD/prebuilt/jniLibs

sum() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
check() { [ "$(sum "$1")" = "$2" ] || { echo "error: $1 does not match its pinned SHA-256" >&2; exit 1; }; }

if [ "$(git -C "$SDK" rev-parse HEAD 2>/dev/null)" != "$PIN" ]; then
  echo "error: $SDK is not checked out at $PIN (run: git submodule update --init $SDK)" >&2
  exit 1
fi
check "$PK_PATH" "$PK_SHA"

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
fetch "$KMP_ZIP" "$KMP_SHA"

rm -rf "$KMP"
mkdir -p "$KMP/ios"
cp -r "$tmp/kmp/kotlin" "$KMP/"
cp -r "$tmp/kmp/cinterop" "$KMP/"
for dir in ios-arm64 ios-simulator-arm64; do
  cp -r "$tmp/kmp/ios/$dir" "$KMP/ios/"
done

for abi in arm64-v8a armeabi-v7a x86_64; do
  mkdir -p "$JNI/$abi"
  cp "$tmp/android/jniLibs/$abi/libperseverus_sdk.so" "$JNI/$abi/"
done
for dir in linux-x86-64 win32-x86-64 darwin-aarch64 darwin-x86-64; do
  mkdir -p "$RES/$dir"
  cp "$tmp"/jvm/jna/"$dir"/* "$RES/$dir/"
done

(
  cd "$MOD"
  find prebuilt src -type f \( -path 'prebuilt/*' -o -path 'src/jvmMain/resources/*' \) \
    | LC_ALL=C sort | while read -r f; do echo "$(sum "$f")  $f"; done
  echo "$(sum "../$PK_PATH")  ../$PK_PATH"
) > "$MOD/SHA256SUMS"
echo "perseverus $TAG ready; see $MOD/SHA256SUMS"
