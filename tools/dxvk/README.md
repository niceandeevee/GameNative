# DXVK 2.7.1-gplasync, tuned

`build.sh` (run by `.github/workflows/build-dxvk.yml`) builds the package `2.7.1-gplasync-arm64ec-tuned`:
- `system32`: native ARM64EC (`-march=armv8.6-a+fp16 -mtune=cortex-x4`). 64-bit games' DXVK calls run without FEX.
- `syswow64`: i686 with full LTO and SSE4.2/POPCNT (`-march=nehalem`; every FEX build reports those). It still
  runs under FEX, but executes less code per call. It links the UCRT instead of msvcrt.

`dxvk-2.7.1-gplasync.patch` is Ph42oN/dxvk-gplasync 2.7.1-1 with its global config patch, plus fixes for building
with LLVM 23's libc++ (a missing `<algorithm>`, a `std::tuple()` key).

`dxvk-2.7.1-uma-chunks.patch` keeps less spare memory on devices where the GPU shares system memory: device chunks of
at most 64 MB instead of 256 MB, mapped chunks that aren't sized for three copies of a resource, and one empty mapped
chunk kept per memory type instead of four. Resources too large for a chunk get their own allocation.

`dxvk-2.7.1-memory-reserve.patch` keeps `DXVK_MEMORY_RESERVE_MB` (0 by default) out of the memory budget games see. The
app sets it under gamescope, whose Vulkan driver bypasses the wrapper that does this otherwise (`tools/wrapper`).
