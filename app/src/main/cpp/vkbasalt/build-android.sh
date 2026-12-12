#!/usr/bin/env bash
# Rebuilds app/src/main/jniLibs/arm64-v8a/libvkbasalt_gn.so from this directory.
# Needs CMake, Ninja and NDK 27.3.13750724 (ANDROID_NDK_HOME or the SDK default path).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/27.3.13750724}"
out="$(mktemp -d)"
cmake -S "$here" -B "$out" -G Ninja -Wno-dev \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release
ninja -C "$out"
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded \
    -o "$here/../../jniLibs/arm64-v8a/libvkbasalt_gn.so" "$out/libvkbasalt_gn.so"
rm -rf "$out"
