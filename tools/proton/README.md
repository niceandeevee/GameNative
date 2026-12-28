# Tuned Proton (arm64ec)

`.github/workflows/build-proton-tuned.yml` builds GameNative/proton-wine at tag `proton-11.0-3-20261222`, moved
onto a newer Valve commit (`experimental_11.0`, 99e19772ac, 2026-12-18; the tag itself sits on `proton_11.0`
957ac7cfa4), for arm64ec only. It follows the steps of that repository's `build-proton.yml` and adds the patches in
this directory. It publishes `proton-11.0-3-arm64ec-12-tuned.wcp` as the release `proton-11.0-3-arm64ec-12-tuned`.
In the app, the package's content id is `proton-11.0-3-arm64ec-tuned-12`
(`versionName` 11.0-3-arm64ec-tuned, `versionCode` 11).

## Newer Valve base

`rebase.sh` checks out the Valve commit, adds the files GameNative has on top of its own base, and replaces the
four `android/patches` files that don't apply there with the ports in `patches/android`:
- `dlls_ntdll_unix_env_c_android_language`, `server_hybrid_x64_clients`: context only.
- `dlls_ntdll_unix_socket_c_recv_fastpath`: Valve's reply has a new field, so `poll_fastpath` follows it.
- `dlls_ntdll_signal_arm64ec_c_fast_continue`: Valve keeps the upper YMM halves in V16-V31. A context without
  xstate must leave them alone, as the syscall does, so the shortcut passes the live registers on.
`dlls_ntdll_cpsr_reserved_bits` is dropped: that Valve tree has it.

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
   - (Valve's acquire/release, exception directory, time zone and mmdevapi changes are part of the new base.)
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
   - Alertable `NtDelayExecution` (`SleepEx(n, TRUE)`) waits on the thread's in-process alert object instead of a
     server-side timer.
   - `ReadAcquire`/`WriteRelease` on ARM64EC use real acquire/release atomics.
   - `RtlQueryPerformanceCounter` reads `CNTVCT_EL0` on ARM64 and ARM64EC. It
     scales by `CNTFRQ_EL0` and calibrates once against
     `NtQueryPerformanceCounter`. `WINE_FAST_QPC=0` disables this.
   - Vector `memcpy`/`memmove` in ntdll and msvcrt/ucrtbase on ARM64 and ARM64EC.
   - wineserver gets `UNIX_LTO_FLAGS`.
   - GameNative/proton-wine #186: crypt32 closed each certificate file twice, which could close another thread's file.
   - GameNative/proton-wine #188: a C++ rethrow with no exception being handled is passed on instead of crashing.
   - #129: `RtlIsEcCode` no longer reads past its bitmap, which could end a 64-bit program with no crash report.
   - #176: an exception whose stack walk returns to the same place stops instead of looping forever.
   - #167: when address space is short, the second search for a free area uses the real limits.
   - #144: a leftover pointer in DNS results is cleared.
   - #161: the external semaphore instance extension is only requested when the driver has it.
   - #163, #162: XAudio2 mastering voice errors and `GetImmediateContext2` (wined3d) are returned properly.
   - #187: the virtual desktop's monitor has an EDID (Unreal Engine 4.16 looks for one).
   - #143 (not merged upstream): a thread that yields 100 times back to back sleeps 50 us per further yield
     (Unity's render thread). `WINE_SLEEP0_THROTTLE=50000,250,0` turns only this off.
   - 0024 (ours): the read-only sections of x86 DLLs of 16 MB and more are shared between processes. They are kept laid
     out and relocated in `WINE_IMAGE_CACHE_DIR` (set by the app, `WineImageCache`), written once when a second running
     process loads the DLL. A page a program changes gets an anonymous copy, which Android needs to run it.
     An empty `WINE_IMAGE_CACHE_DIR` turns it off.
   - 0025 (ours): an ARM64EC image that a program maps itself gets its dispatcher pointers, so it can be called
     (`tests/self-mapped-images.c`).
   - 0026 (ours): what is read-only in Wine's own DLLs and other ARM64 ones is mapped from the DLL file, so all
     processes share it. A page that is written to is copied. `WINE_SHARE_IMAGES=0` turns it off.
   - 0027 (ours): `WINE_VK_MAP_HIGH=1` puts mapped GPU memory at the top of a 32-bit process, away from the program's
     own allocations. Off by default; set for the Black Ops games.
   - 0028 (ours): a GDI+ bitmap made from a caller's DIB (`GdipCreateBitmapFromGdiDib`) uses that memory, as on Windows,
     so what is drawn on it is visible to the program. Axis & Allies (2004) draws its menu text this way.
   - 0029 (ours): GDI+ keeps the memory DCs and the fallback fonts it measures text with, instead of making and finding
     them again for every text.
   - 0030 (ours): `WINE_GDIPLUS_NO_FALLBACK_FONTS=1` makes GDI+ use only the font asked for, and remembers the size of a
     character that font doesn't have. Other alphabets may not show then. Set for Axis & Allies (2004) only.
   - 0031 (ours): text calls keep the font shaping caches they use, one per call at a time. Two threads that drew Hebrew
     or Arabic in the same font crashed or hung before.
   - 0032 (ours): programs share the font list the first one made; a font with variations is parsed once.
   - 0033 (ours): the server says why the userspace ntsync region can't be used.
   - 0034 (ours): logs which programs start the Vulkan driver.
   - 0035 (ours): win32u keeps the list of GPUs in the registry, so the desktop process no longer starts the Vulkan
     driver on every launch. The driver is asked again when it, its settings or the system version change.
   - 0036 (ours): services.exe starts services that don't depend on each other at the same time. The drivers of root
     devices (winebus, for controllers) still come last and are waited for.
   - 0037 (ours): wineboot prepares the session while the services start, unless the prefix needs an update. With 0036,
     a cold start takes 2.2 s instead of 2.8 s in the emulator.
   - 0038 (ours): explorer doesn't look for tabtip and xalia, which only serve Steam's keyboard and overlay.
   - 0039 (ours): shell32 and the Vulkan loader stay loaded once used.
   - 0040 (ours): a process no longer inherits the server socket of another one that is started at the same moment. If
     that one died early, the thread that started it waited forever.
4. `ntsync-android/` patches GameNative/ntsync-android v0.2.0:
   - Adds `ntsync_init_fd()`. It doesn't `flock()` the fd: Android doesn't let apps lock a memfd, which left tuned-6 to
     tuned-11 on slow server-side synchronization. A failed start is no longer remembered, so the file still works then.
     The log must say "using userspace ntsync (memfd region)".
   - The region lock is a futex word with the holder's thread id, taken over when that thread is gone. Bionic has no robust
     mutexes, so a program that ended while holding the lock left every Wine process waiting (`tests/dead_holder.rs`).
   - Adds a release profile with `lto = "fat"`, `codegen-units = 1` and
     `panic = "abort"`. Every export is `extern "C"` with no `catch_unwind`, so
     a panic already aborts at the FFI boundary.
   - Adds `+lse,+rcpc` target features. There is no `target-cpu=cortex-x4`,
     because that would enable SVE2, which the Snapdragon 8 Gen 3 does not
     expose.

## Regenerating patches

Run `rebase.sh`, the pre patches, `tools/make_requests` and `tools/make_specfiles`, and every enabled entry of
`android/patches`, then the post patches; `git diff` of a step in that tree is its patch.
