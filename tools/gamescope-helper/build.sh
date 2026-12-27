#!/bin/sh
# Builds gn-activate-arm64.exe into the app's assets. Needs llvm-mingw's aarch64 clang (CC).
set -e
cd "$(dirname "$0")"
${CC:-aarch64-w64-mingw32-clang} -Oz -Wall -Wextra -nostdlib -ffreestanding -fno-builtin -fno-ident -s \
    -Wl,--entry=start,--subsystem,console,--no-insert-timestamp \
    -o ../../app/src/main/assets/gamescope/gn-activate-arm64.exe gn-activate.c -luser32 -lkernel32
