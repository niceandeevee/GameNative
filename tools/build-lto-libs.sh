#!/usr/bin/env bash
# Rebuilds the prebuilt native libraries that no other script covers, all with full LTO and the
# Snapdragon 8 Gen 3 tuning from app/src/main/cpp/cpu.cmake (-march=armv8.6-a+fp16 -mtune=cortex-x4),
# 16 KB pages, Release, and installs them into jniLibs:
#   main:   libasurface_renderer.so, libahbimage.so (asurfacerenderer/), libevshim.so (evshim/),
#           liblsfg-vk-layer.so (lsfg-vk-android submodule), lib7zx.so (sevenzx/build.sh)
#   modern: libxconnectorpatch.so (xconnectorpatch/), libwinlator.so (CMakeLists.txt; winlator/drawable.c is the copy it shipped with),
#           libmain_hook.so (adrenotools submodule, built through extras/)
# Exported symbols and NEEDED entries match the files these builds replaced.
# Prerequisites: git submodule update --init --recursive app/src/main/cpp/extras/adrenotools
#   app/src/main/cpp/lsfg-vk-android; cmake, ninja, glslangValidator, git; NDK 30.0.16248370.
# evshim needs the SDL2 headers only (it dlopens SDL at runtime); they are cloned from libsdl-org.
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CPP="$REPO/app/src/main/cpp"
NDK="${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/30.0.16248370}"
TC="$NDK/build/cmake/android.toolchain.cmake"
BIN="$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin | head -1)"
B="${LTO_LIBS_BUILD_DIR:-$(mktemp -d)}"
CPU="-march=armv8.6-a+fp16 -mtune=cortex-x4"
COMMON=(-G Ninja -DCMAKE_TOOLCHAIN_FILE="$TC" -DANDROID_ABI=arm64-v8a -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release)
MAIN="$REPO/app/src/main/jniLibs/arm64-v8a"; MODERN="$REPO/app/src/modern/jniLibs/arm64-v8a"
install_so() { "$BIN/llvm-strip" --strip-unneeded -o "$2/$(basename "$1")" "$1"; }

cmake -S "$CPP/asurfacerenderer" -B "$B/asr" "${COMMON[@]}" -DANDROID_PLATFORM=android-26
ninja -C "$B/asr" asurface_renderer ahbimage
install_so "$B/asr/libasurface_renderer.so" "$MAIN"; install_so "$B/asr/libahbimage.so" "$MAIN"

[ -d "$B/sdl" ] || git clone -q --depth 1 -b release-2.30.10 https://github.com/libsdl-org/SDL.git "$B/sdl"
mkdir -p "$B/inc"; ln -sfn "$B/sdl/include" "$B/inc/SDL2"
cmake -S "$CPP/evshim" -B "$B/evshim" "${COMMON[@]}" -DANDROID_PLATFORM=android-26 -DCMAKE_C_FLAGS="-I$B/inc"
ninja -C "$B/evshim"; install_so "$B/evshim/libevshim.so" "$MAIN"

cmake -S "$CPP/xconnectorpatch" -B "$B/xc" "${COMMON[@]}" -DANDROID_PLATFORM=android-26
ninja -C "$B/xc"; install_so "$B/xc/libxconnectorpatch.so" "$MODERN"

cmake -S "$CPP" -B "$B/root" "${COMMON[@]}" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static
ninja -C "$B/root" winlator; install_so "$B/root/libwinlator.so" "$MODERN"

cmake -S "$CPP/extras" -B "$B/extras" "${COMMON[@]}" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static
ninja -C "$B/extras" main_hook; install_so "$(find "$B/extras" -name libmain_hook.so | head -1)" "$MODERN"

F="-DVK_USE_PLATFORM_ANDROID_KHR $CPU -flto=full"
cmake -S "$CPP/lsfg-vk-android" -B "$B/lsfg" "${COMMON[@]}" -DANDROID_PLATFORM=android-28 \
    -DLSFGVK_ANDROID_WINE=ON -DVOLK_STATIC_DEFINES=VK_USE_PLATFORM_ANDROID_KHR \
    "-DCMAKE_C_FLAGS=$F" "-DCMAKE_CXX_FLAGS=$F" \
    "-DCMAKE_SHARED_LINKER_FLAGS=-flto=full -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
cmake --build "$B/lsfg" --parallel
"$BIN/llvm-strip" --strip-unneeded -o "$MAIN/liblsfg-vk-layer.so" "$B/lsfg/liblsfg-vk.so"

NDK="$NDK" bash "$CPP/sevenzx/build.sh"
echo "Installed into $MAIN and $MODERN"
