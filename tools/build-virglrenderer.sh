#!/usr/bin/env bash
# Builds libvirglrenderer.so from app/src/main/cpp/virglrenderer and installs it into the modern jniLibs
# (the only flavor that ships it). Gradle does not build it: the committed file is what ships, so run this
# after a change under virglrenderer/ and commit the result.
#
# Build settings: API 26, 16 KB pages, Release, CPU tuning and full LTO from ../lto.cmake.
# Prerequisites: cmake, ninja; Android NDK 30.0.16248370 (set ANDROID_NDK_HOME or let the script probe).
set -euo pipefail

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CPP="$REPO/app/src/main/cpp"
NDK_VERSION="30.0.16248370"
NDK="${ANDROID_NDK_HOME:-}"
if [ -z "$NDK" ]; then
    for candidate in "$HOME/Library/Android/sdk/ndk/$NDK_VERSION" "$HOME/Android/Sdk/ndk/$NDK_VERSION" "/opt/android-sdk/ndk/$NDK_VERSION"; do
        if [ -d "$candidate" ]; then NDK="$candidate"; break; fi
    done
fi
[ -d "$NDK" ] || { echo "Android NDK $NDK_VERSION not found; set ANDROID_NDK_HOME" >&2; exit 1; }

BUILD="${VIRGLRENDERER_BUILD_DIR:-$(mktemp -d)}"
cmake -S "$CPP/virglrenderer" -B "$BUILD" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-26 \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_BUILD_TYPE=Release
ninja -C "$BUILD" virglrenderer

STRIP="$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin | head -1)/llvm-strip"
"$STRIP" --strip-unneeded "$BUILD/libvirglrenderer.so"
cp "$BUILD/libvirglrenderer.so" "$REPO/app/src/modern/jniLibs/arm64-v8a/libvirglrenderer.so"
echo "Installed libvirglrenderer.so into the modern jniLibs"
