# Tuned Proton (arm64ec)

`.github/workflows/build-proton-tuned.yml` builds GameNative/proton-wine at tag
`proton-11.0-3-20261220`, the source of the `proton-11.0-3-arm64ec-6` package,
for arm64ec only. It follows the steps of that repository's `build-proton.yml`
and adds the patches in this directory. It publishes
`proton-11.0-3-arm64ec-6-tuned.wcp` as the release `proton-11.0-3-arm64ec-6-tuned`.
In the app, the package's content id is `proton-11.0-3-arm64ec-tuned-6`
(`versionName` 11.0-3-arm64ec-tuned, `versionCode` 6).

## Patch order

1. `patches/pre/` are applied to the clean tag before `autogen.sh`:
   - `-march=armv8.6-a+fp16 -mtune=cortex-x4` for the Unix side (`C_OPTS`) and
     for the ARM64EC and ARM64 PE DLLs (`arm64ec_CFLAGS`, `aarch64_CFLAGS`). The
     i386 DLLs keep `CROSSCFLAGS`.
   - `-flto=full` for the Unix `.so` files and wineserver only, through a new
     `UNIX_LTO_FLAGS` configure variable that is appended to
     `UNIXDLLFLAGS`/`UNIXLDFLAGS`. The loader and preloader are not LTO-built.
   - Override with the `TUNE_FLAGS`, `arm64ec_CFLAGS`, `aarch64_CFLAGS` or
     `UNIX_LTO_FLAGS` environment variables. Set one to empty to turn it off.
2. `build-step-arm64ec.sh --configure` runs `configure` and applies the
   upstream `android/patches`.
3. `patches/post/` are applied on top of that, in order:
   - Cherry-picks from Valve `experimental_11.0`:
     - 9de060ec81: ARM64 acquire/release without full barriers (hand-merged).
     - e302dec544 and 7def94f760: cached exception directory.
     - c5b7f3fbed: time zone cache. The hunk that depends on a commit missing
       here keeps the old code.
     - eec8f484c8: mmdevapi QPC.
   - Memfd for anonymous sections and for the session, queue and input shared
     memory. The raw `memfd_create` system call is tried with `MFD_EXEC` and
     then without it. Sections that may be mapped executable keep the temp
     file. `WINE_MAPPING_MEMFD=0` disables this.
   - The userspace ntsync region is a memfd that wineserver creates and sends to
     each client in `init_first_thread`, using the sentinel
     `NTSYNC_ANDROID_REGION_FD_BY_SERVER`. It stays a file when
     `WINE_HYBRID_X64_LOADER` is set, because the x86-64 Linux Wine finds it by
     path, or when `WINE_NTSYNC_MEMFD=0`.
   - `NtDelayExecution` from upstream Wine 48d67d33. The `sleep0_reset` calls
     are kept.
   - `RtlQueryPerformanceCounter` reads `CNTVCT_EL0` on ARM64 and ARM64EC. It
     scales by `CNTFRQ_EL0` and calibrates once against
     `NtQueryPerformanceCounter`. `WINE_FAST_QPC=0` disables this.
   - Vector `memcpy`/`memmove` in ntdll and msvcrt/ucrtbase on ARM64 and ARM64EC.
   - wineserver gets `UNIX_LTO_FLAGS`.
4. `ntsync-android/` patches GameNative/ntsync-android v0.2.0:
   - Adds `ntsync_init_fd()`.
   - Adds a release profile with `lto = "fat"`, `codegen-units = 1` and
     `panic = "abort"`. Every export is `extern "C"` with no `catch_unwind`, so
     a panic already aborts at the FFI boundary.
   - Adds `+lse,+rcpc` target features. There is no `target-cpu=cortex-x4`,
     because that would enable SVE2, which the Snapdragon 8 Gen 3 does not
     expose.

## Regenerating patches

The patches were made in a clone of proton-wine:
- The pre patch was made against the tag.
- The post patches were made against the tag after `tools/make_requests` and
  `tools/make_specfiles` (which `autogen.sh` runs), the tools patches, and
  every enabled entry of `android/patches`. Running `git format-patch` from
  that state reproduces them.
