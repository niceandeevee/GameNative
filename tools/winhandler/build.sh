#!/bin/sh
# build.sh <llvm-mingw dir> [aarch64|x86_64] [output]
# No C runtime is linked in; imports are KERNEL32, msvcrt, SHELL32, USER32 and WS2_32, as the original.
set -e
arch=${2:-aarch64}
flags=; [ "$arch" = aarch64 ] && flags="-march=armv8-a -mno-outline-atomics"
"$1/bin/$arch-w64-mingw32-clang" -O2 $flags -Wall -ffreestanding -fno-builtin -fno-stack-protector -fasynchronous-unwind-tables \
    -Wl,--major-subsystem-version,5 -Wl,--minor-subsystem-version,2 -Wl,--disable-tsaware \
    -nostdlib -mwindows -Wl,-e,WinMainCRTStartup -Wl,--stack,2097152 -Wl,--no-insert-timestamp -s \
    -o "${3:-winhandler.exe}" "$(dirname "$0")/winhandler.c" \
    -lkernel32 -lmsvcrt-os -lshell32 -luser32 -lws2_32
# The app ships the aarch64 build as app/src/main/assets/winhandler/winhandler-arm64.exe (see ArmWinHandler.kt).
