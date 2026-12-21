#!/bin/bash
# Builds lib7zx.so, an Android executable, from the public-domain LZMA SDK (26.06) decoder.
# Z7_LZMA_DEC_OPT + Asm/arm64/LzmaDecOpt.S: 7-Zip's ARM64 assembly LZMA decoder loop.
# -march=armv8.6-a includes CRC32, so 7zCrc.c uses the hardware CRC instructions.
set -e
cd "$(dirname "$0")"
NDK=${NDK:-$HOME/Library/Android/sdk/ndk/27.3.13750724}
BIN=$(ls -d $NDK/toolchains/llvm/prebuilt/*/bin | head -1)
SRC="sevenzx.c lzma/7zAlloc.c lzma/7zArcIn.c lzma/7zBuf.c lzma/7zBuf2.c lzma/7zCrc.c lzma/7zCrcOpt.c lzma/7zDec.c lzma/7zStream.c lzma/Bcj2.c lzma/Bra.c lzma/Bra86.c lzma/BraIA64.c lzma/CpuArch.c lzma/Delta.c lzma/Lzma2Dec.c lzma/LzmaDec.c lzma/Ppmd7.c lzma/Ppmd7Dec.c lzma/Asm/arm64/LzmaDecOpt.S"
$BIN/aarch64-linux-android26-clang -O3 -march=armv8.6-a+fp16 -mtune=cortex-x4 -flto=full -DZ7_PPMD_SUPPORT -DZ7_EXTRACT_ONLY -DZ7_LZMA_DEC_OPT -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -o ../../jniLibs/arm64-v8a/lib7zx.so $SRC
$BIN/llvm-strip ../../jniLibs/arm64-v8a/lib7zx.so
ls -la ../../jniLibs/arm64-v8a/lib7zx.so
