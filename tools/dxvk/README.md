# DXVK 2.7.1-gplasync, tuned

`build.sh` (run by `.github/workflows/build-dxvk.yml`) builds the package `2.7.1-gplasync-arm64ec-tuned`:
- `system32`: native ARM64EC (`-march=armv8.6-a+fp16 -mtune=cortex-x4`). 64-bit games' DXVK calls run without FEX.
- `syswow64`: i686 with full LTO and SSE4.2/POPCNT (`-march=nehalem`; every FEX build reports those). It still
  runs under FEX, but executes less code per call. It links the UCRT instead of msvcrt.

`dxvk-2.7.1-gplasync.patch` is Ph42oN/dxvk-gplasync 2.7.1-1 with its global config patch, plus fixes for building
with LLVM 23's libc++ (a missing `<algorithm>`, a `std::tuple()` key).
