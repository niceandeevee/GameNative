#!/usr/bin/env bash
# Builds the "Wrapper" Vulkan driver shim (libvulkan_wrapper.so) with RGBA swapchain support and packs it as
# app/src/main/assets/graphics_driver/wrapper-gn.tzst, which the app unpacks over the downloaded wrapper package.
# The commit is the one the package's own library was built from (same assert lines and build date); on top of it come
# rgba-swapchain.patch, memory-reserve.patch (keeps WRAPPER_MEMORY_RESERVE_MB, 1536 by default, out of the memory budget
# games see; 0 turns it off), full LTO, -O3 and the Snapdragon 8 Gen 3 tuning from app/src/main/cpp/cpu.cmake.
# Prerequisites: meson, ninja, flex, bison, glslang, python mako/yaml/packaging,
# dpkg-deb, zstd, NDK 30.0.16248370.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
NDK="${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/30.0.16248370}"
BIN="$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin | head -1)"
W="${WRAPPER_BUILD_DIR:-$(mktemp -d)}"
COMMIT=e03c3486fcd
API=28
TERMUX=https://packages-cf.termux.dev/apt/termux-main

if [ ! -d "$W/src" ]; then
    git clone -q --filter=blob:none --no-checkout https://github.com/GameNative/mesa.git "$W/src"
    git -C "$W/src" checkout -q --detach "$COMMIT"
    git -C "$W/src" apply "$HERE/rgba-swapchain.patch"
    git -C "$W/src" apply "$HERE/memory-reserve.patch"
fi

# X11 and DRM headers and link libraries; the app's image has the libraries themselves.
if [ ! -d "$W/sys" ]; then
    mkdir -p "$W/debs" "$W/sys.tmp"
    curl -fsS -o "$W/debs/Packages" "$TERMUX/dists/stable/main/binary-aarch64/Packages"
    for p in libdrm libandroid-shmem libxcb libx11 libxshmfence libxext libxrandr libxrender xorgproto libxau libxdmcp; do
        read -r path sum < <(awk -v p="Package: $p" '$0==p{f=1} f&&/^Filename:/{a=$2} f&&/^SHA256:/{s=$2} f&&/^$/{exit} END{print a, s}' "$W/debs/Packages")
        deb="$W/debs/$(basename "$path")"
        curl -fsS -o "$deb" "$TERMUX/$path"
        echo "$sum  $deb" | sha256sum -c --quiet -
        dpkg-deb -x "$deb" "$W/sys.tmp"
    done
    mv "$W/sys.tmp" "$W/sys"
fi
P="$W/sys/data/data/com.termux/files/usr"
sed -i "s|/data/data/com.termux/files/usr|$P|g; s|$W/sys$W/sys|$W/sys|g" "$P"/lib/pkgconfig/*.pc "$P"/share/pkgconfig/*.pc 2>/dev/null || true

# The app's image provides System V shared memory under this name, not Termux's libandroid-shmem.
mkdir -p "$W/stub"
echo 'void libandroid_shmat(void){} void libandroid_shmctl(void){} void libandroid_shmdt(void){} void libandroid_shmget(void){}' > "$W/stub/s.c"
"$BIN/aarch64-linux-android$API-clang" -shared -Wl,-soname,libandroid-sysvshm.so -o "$W/stub/libandroid-sysvshm.so" "$W/stub/s.c"

ARGS="'-D__ANDROID_UNAVAILABLE_SYMBOLS_ARE_WEAK__', '-D__TERMUX__', '-D__USE_GNU', '-U__ANDROID__', '-I$P/include', '-include', 'fcntl.h', '-include', 'unistd.h', '-march=armv8.6-a+fp16', '-mtune=cortex-x4', '-flto=full'"
LINK="'-L$W/stub', '-L$P/lib', '-landroid-sysvshm', '-flto=full', '-Wl,-O2', '-Wl,-z,max-page-size=16384'"
cat > "$W/cross.txt" <<CROSS
[binaries]
c = '$BIN/aarch64-linux-android$API-clang'
cpp = '$BIN/aarch64-linux-android$API-clang++'
ar = '$BIN/llvm-ar'
strip = '$BIN/llvm-strip'
pkg-config = 'pkg-config'

[properties]
pkg_config_libdir = '$P/lib/pkgconfig:$P/share/pkgconfig'

[built-in options]
c_args = [$ARGS]
cpp_args = [$ARGS]
c_link_args = [$LINK]
cpp_link_args = [$LINK]

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8-a'
endian = 'little'
CROSS

rm -rf "$W/build"
meson setup "$W/build" "$W/src" --cross-file "$W/cross.txt" -Dbuildtype=release -Dcpp_rtti=false -Dgbm=disabled \
    -Dopengl=false -Dllvm=disabled -Dshared-llvm=disabled -Dplatforms=x11 -Dgallium-drivers= -Dxmlconfig=disabled \
    -Dvulkan-drivers=wrapper
ninja -C "$W/build" src/vulkan/wrapper/libvulkan_wrapper.so

rm -rf "$W/stage"; mkdir -p "$W/stage/usr/lib"
"$BIN/llvm-strip" --strip-unneeded -o "$W/stage/usr/lib/libvulkan_wrapper.so" "$W/build/src/vulkan/wrapper/libvulkan_wrapper.so"
chmod 700 "$W/stage/usr" "$W/stage/usr/lib"; chmod 600 "$W/stage/usr/lib/libvulkan_wrapper.so"
OUT="$REPO/app/src/main/assets/graphics_driver"; mkdir -p "$OUT"
tar -C "$W/stage" --owner=0 --group=0 --numeric-owner --sort=name --mtime='2026-12-23 00:00Z' -cf - usr | zstd -19 -q -f -o "$OUT/wrapper-gn.tzst"
sha256sum "$W/stage/usr/lib/libvulkan_wrapper.so" "$OUT/wrapper-gn.tzst"
