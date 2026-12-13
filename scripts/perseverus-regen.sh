#!/usr/bin/env bash
# Rebuild the Perseverus native libraries and Kotlin bindings from vendor/perseverus-sdk.
#
#   scripts/perseverus-regen.sh <android|linux|windows|macos>
#
# Follows the SDK's docs/08-building.md. Needs rustup; android also needs cargo-ndk and
# ANDROID_NDK_HOME (committed libraries were built with NDK 28.2.13676358), windows needs
# mingw-w64, macos runs on a Mac. The Rust toolchain is pinned below and local paths are
# remapped, so the same toolchains should rebuild the same bytes in another checkout.
# Outputs go to perseverus/ and are committed; Gradle never runs Rust.
set -euo pipefail
cd "$(dirname "$0")/.."

PIN=46e49f35eacb676d07f959ecfb6b1f8240083111
SDK=vendor/perseverus-sdk
MOD=perseverus
RES=$MOD/src/jvmMain/resources
GEN=$MOD/src/commonMain/kotlin/generated
export CARGO_TARGET_DIR="$PWD/build/perseverus-cargo"
export RUSTUP_TOOLCHAIN=1.100.1
# Panic messages embed source paths; without the remap they hold this machine's home and checkout.
REMAP="--remap-path-prefix=$PWD=. --remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=/cargo"

if [ "$(git -C "$SDK" rev-parse HEAD 2>/dev/null)" != "$PIN" ]; then
  echo "error: $SDK is not checked out at $PIN (run: git submodule update --init $SDK)" >&2
  exit 1
fi
if [ -n "$(git -C "$SDK" status --porcelain)" ]; then
  echo "error: $SDK has local changes" >&2
  exit 1
fi
rustup toolchain install "$RUSTUP_TOOLCHAIN" --profile minimal

# build <rust-target> <jna-dir> <file> [extra rustflags]: builds one desktop library into resources.
build() {
  rustup target add "$1"
  (cd "$SDK" && RUSTFLAGS="$REMAP ${4:-}" cargo build --release --locked -p perseverus-sdk --lib --target "$1")
  mkdir -p "$RES/$2"
  cp "$CARGO_TARGET_DIR/$1/release/$3" "$RES/$2/$3"
  LIB="$PWD/$RES/$2/$3"
}

case "${1:-}" in
  android)
    : "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
    rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
    out="$PWD/$MOD/prebuilt/jniLibs"
    (cd "$SDK" && RUSTFLAGS="$REMAP" cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o "$out" \
      build --release --locked -p perseverus-sdk --lib)
    # cargo-ndk also copies the workspace's other cdylib; only perseverus_sdk is used.
    find "$out" -type f ! -name libperseverus_sdk.so -delete
    LIB="$out/arm64-v8a/libperseverus_sdk.so"
    ;;
  linux) build x86_64-unknown-linux-gnu linux-x86-64 libperseverus_sdk.so ;;
  windows)
    # The linker would stamp the build time into the DLL, and its symbol table holds the build path and a random temp dir.
    # Built here, but copied into the tree only after the bindings check below.
    rustup target add x86_64-pc-windows-gnu
    (cd "$SDK" && RUSTFLAGS="$REMAP -C link-arg=-Wl,--no-insert-timestamp -C link-arg=-Wl,--strip-all" \
      cargo build --release --locked -p perseverus-sdk --lib --target x86_64-pc-windows-gnu)
    windows_dll="$CARGO_TARGET_DIR/x86_64-pc-windows-gnu/release/perseverus_sdk.dll"
    # The stripped DLL has no symbols for the binding generator, so use an unstripped host build of the same commit
    # and only check the committed bindings against it.
    host=$(rustc +"$RUSTUP_TOOLCHAIN" -vV | sed -n 's/^host: //p')
    (cd "$SDK" && RUSTFLAGS="$REMAP" cargo build --release --locked -p perseverus-sdk --lib --target "$host")
    case "$host" in
      *windows*) LIB="$CARGO_TARGET_DIR/$host/release/perseverus_sdk.dll" ;;
      *apple*) LIB="$CARGO_TARGET_DIR/$host/release/libperseverus_sdk.dylib" ;;
      *) LIB="$CARGO_TARGET_DIR/$host/release/libperseverus_sdk.so" ;;
    esac
    ;;
  macos)
    build x86_64-apple-darwin darwin-x86-64 libperseverus_sdk.dylib
    build aarch64-apple-darwin darwin-aarch64 libperseverus_sdk.dylib
    ;;
  *)
    echo "usage: $0 <android|linux|windows|macos>" >&2
    exit 1
    ;;
esac

# Bindings and libraries must come from the same commit, so regenerate them every time.
# The Windows run only checks them (see above): it must not bless a DLL next to bindings of another commit.
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
(cd "$SDK" && cargo run -q --locked -p perseverus-sdk --features bindgen --bin uniffi-bindgen -- \
  generate --library "$LIB" --language kotlin --no-format --out-dir "$tmp")
generated="$tmp/com/btcmedusa/perseverus/perseverus_sdk.kt"
if [ "$1" = windows ]; then
  cmp -s "$generated" "$GEN/com/btcmedusa/perseverus/perseverus_sdk.kt" || {
    echo "error: the committed bindings do not match $SDK at $PIN; run this script for linux first" >&2
    exit 1
  }
else
  mkdir -p "$GEN/com/btcmedusa/perseverus"
  cp "$generated" "$GEN/com/btcmedusa/perseverus/"
fi
if [ "$1" = windows ]; then
  mkdir -p "$RES/win32-x86-64"
  cp "$windows_dll" "$RES/win32-x86-64/perseverus_sdk.dll"
fi

sum() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi; }
(cd "$MOD" && find prebuilt src -type f \( -path 'prebuilt/*' -o -path 'src/jvmMain/resources/*' -o -path 'src/commonMain/resources/*' -o -path 'src/commonMain/kotlin/generated/*' \) \
  | LC_ALL=C sort | while read -r f; do sum "$f"; done) > "$MOD/SHA256SUMS"
echo "perseverus $1 ready; see $MOD/SHA256SUMS"
