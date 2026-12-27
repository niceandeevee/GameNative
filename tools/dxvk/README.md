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

`dxvk-2.7.1-drop-texture-copies.patch` (32-bit D3D9 only) frees the system memory copy of a managed texture once the
image on the GPU has everything: the least recently used ones over `d3d9.textureMemory`, and the rest after 600 frames
without a texture being loaded. DXVK only unmapped them before, so they stayed in Wine's memfds, where no process's memory
shows them. Locking such a texture reads it back from the GPU, and it then keeps its copy; so does a texture edited after
its upload, one locked with `D3DLOCK_NO_DIRTY_UPDATE`, one with a converted format or automatic mips. After 64 read backs
the device stops freeing copies. Off: `DXVK_DROP_TEXTURE_COPIES=0` or `d3d9.dropTextureCopies = False`. Chunks are 4 MB
instead of 64 MB, and the unused end of a chunk is freed with its last texture (it kept whole chunks alive for good).
Test: `tests/texture-copies.c`.
