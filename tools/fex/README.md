# FEX builds

`.github/workflows/build-fex.yml` builds FEX's Wine DLLs (`libwow64fex.dll`, `libarm64ecfex.dll`) from an upstream FEX release plus the patches in `patches/`, and attaches a `.wcp` package to a
`fex-<version name>` GitHub release. Import that file in GameNative's Contents Manager, then pick the version in a
container's FEXCore Version setting. The pack includes FEXOfflineCompiler32.exe and FEXOfflineCompiler64.exe, which
GameNative reads as support for code caches: upstream FEX records code maps and compiles caches in the format the app
uses. (The 64-bit compiler comes from the non-LTO ARM64EC build; its LTO link hits the same lld bug as the DLL.)
Indirect branch records (a gn-series extra) are not added: they are only for a cache server, which the app doesn't use.

Patches:

- `0001-wow64-debug-registers.patch` (32-bit programs, WoW64).
  - **Self-suspend fix (the Plutonium hang):** this Proton build's wow64 asks the CPU backend to suspend a local
    thread while reading its context, the calling thread included. Upstream `BTCpuSuspendLocalThread` is a plain
    `NtSuspendThread`, so `GetThreadContext(GetCurrentThread())` suspended the caller forever. Plutonium's
    bootstrapper does exactly that in its anti-tamper checks and froze on every FEX version. The caller is now
    only suspended for an explicit `NtSuspendThread` syscall (its number is read from the 32-bit ntdll stub);
    otherwise the call succeeds without suspending, as on Windows. Upstream FEX (2611, 2612) implements only instruction
  breakpoints; this adds the rest of the x86 debug register behaviour programs rely on:
  - Data breakpoints (Dr7 R/W 01 write, 11 read/write), emulated with page protection. The watched page is made
    read-only (write watch) or no-access (read/write watch; reads can't be trapped on executable pages). A guest
    access from JIT code is re-run as one single-stepped instruction with the page's real protection, the page is
    trapped again, and if the access touched the watched range `EXCEPTION_SINGLE_STEP` is raised after the
    instruction with the breakpoint's bit in Dr6, as on hardware. Traps are lifted for every syscall and unix call,
    since hardware breakpoints never fire for kernel accesses.
  - The resume flag (EFLAGS.RF): continuing from an instruction breakpoint with RF set runs that instruction once
    without the breakpoint instead of re-raising it forever.
  - Dr6 reports the breakpoint that fired, and BS (bit 14) after a trap-flag single step, as hardware does
    (upstream reported 0, which a handler checking for a genuine single step reads as a debugger).
  - Logging: `gn-dbg <thread>:` lines in the Wine log (Wine debug logging on; written straight to Wine's debug output, so FEX's SilentLog, on by default, doesn't hide them) for every debug register or trap flag change,
    every page watched, every resume-flag step and data breakpoint hit, and every breakpoint or single-step
    exception raised.

  - Tracing for `plutonium-bootstrapper-win32.exe` and `VibeCheck.exe`: every exception raised (registers, code
    around eip, top of stack, EBP-chain call stack), the first 60000 newly compiled blocks (each address twice, then every 500th
    recompile)
    (guest address and first 32 bytes) and the first 20000 syscalls (number and return address) are logged, plus
    each of their emulated thread starts/exits and local thread suspensions, so a stall shows the loop it is in as
    the last blocks compiled. Other programs get none of these lines.

  Rules for changes here: FEX's kernel32 and CRT shims leave some functions UNIMPLEMENTED (calling one terminates
  the process, e.g. GetThreadId) or missing (tolower would import the 64-bit C runtime); check a patched object's
  undefined symbols against upstream's (`llvm-nm --undefined-only`) and add none beyond ntdll calls.

  - EFLAGS as a CPU reports them (also touches `FEXCore/.../OpcodeDispatcher.cpp`, so it applies to 64-bit code
    too): POPF follows user-mode semantics (only CF, PF, AF, ZF, SF, TF, DF, OF, NT, AC, ID change; IOPL, VM, VIF,
    VIP stay 0, RF is cleared; a 16-bit POPF keeps AC/ID), and 32-bit contexts carry only architectural flags.
    Upstream stored the popped value verbatim and packed FEX's own NZCV bytes into bits 24-31 of context EFLAGS;
    Plutonium's bootstrapper saw EFLAGS 0x80155E07 in a single-step handler and then failed its stack cookie check.
  - FEX's own errors, asserts and unimplemented-function reports go to the Wine log (as `gn-dbg <thread>: FEX ...`)
    even with SilentLog, FEX's default, which otherwise drops every FEX message.

  - Since FEX 2612, WoW64 JIT traps (single steps, int3, generated faults) reach `Exception::RaiseException` through
    the fault-free `SynchronousExceptionHandler` instead of a host exception; the debug register handling runs in
    `RaiseException`, so both paths get it. When a trap belonged only to an internal step, the host-fault path resumes
    through the dispatcher as before and the synchronous path continues at BTCpuSimulate's entry context (`NtContinue`),
    which re-enters the JIT from the thread state.

  Limits: other threads can miss a watched access while a page's trap is lifted (a syscall or another thread's
  step); a watch on a page that is already not writable, or on a stack page touched by exception dispatch, isn't
  caught; I/O breakpoints (R/W 10) and general detect (GD) are not emulated.

- `0002-lazy-code-cache-loading.patch` (WoW64 and ARM64EC, Wine only): code caches are loaded page by page as code is first
  run, instead of copied whole into every process that loads the image. `FEX_ENABLELAZYCODECACHINGWIP=0` in a container's
  environment turns it off. The comment in `CodeCache.cpp` explains how pages are published.
- `0003-compact-lookup-cache.patch`: the records FEX keeps for every translated block take 87 bytes instead of 201
  (300k blocks with 2 links each, measured natively). The code cache files are unchanged.
