#!/usr/bin/env bash
# Builds libgndownload.so (the Rust Steam download engine behind GameDownloadService) for
# arm64-v8a and installs it into app/src/main/jniLibs. The Build Modern APK workflow runs this
# on every build whose Rust sources changed; the .so is not checked in.
#
# Prerequisites: rustup target add aarch64-linux-android, and an Android NDK
# (ANDROID_NDK_HOME, else ANDROID_NDK_LATEST_HOME, else $HOME/Android/Sdk/ndk/30.0.16248370).
set -euo pipefail

RUST_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../app/src/main/cpp/gn-download/rust" && pwd)"
JNILIBS="$(cd "$RUST_DIR/../../.." && pwd)/jniLibs"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-$HOME/Android/Sdk/ndk/30.0.16248370}}"
HOST_TAG="linux-x86_64" # darwin-x86_64 on macOS

export PATH="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin:$PATH"
export CC_aarch64_linux_android=aarch64-linux-android26-clang
export AR_aarch64_linux_android=llvm-ar
# The bundled C code (liblzma, zstd, ring) gets the same CPU tuning as the Rust code (.cargo/config.toml),
# without SVE: Snapdragon chips have it disabled, so an SVE instruction is SIGILL.
export CFLAGS_aarch64_linux_android="-mcpu=cortex-a720+crypto+nosve+nosve2"

cd "$RUST_DIR"
cargo build --release --locked --target aarch64-linux-android
mkdir -p "$JNILIBS/arm64-v8a"
cp target/aarch64-linux-android/release/libgndownload.so "$JNILIBS/arm64-v8a/libgndownload.so"
echo "Installed $JNILIBS/arm64-v8a/libgndownload.so ($(du -h "$JNILIBS/arm64-v8a/libgndownload.so" | cut -f1))"
