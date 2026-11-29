# FEX builds

`.github/workflows/build-fex.yml` builds FEX's Wine DLLs (`libwow64fex.dll`, `libarm64ecfex.dll`) from an upstream FEX release plus the patches in `patches/`, and attaches a `.wcp` package to a
`fex-<version name>` GitHub release. Import that file in GameNative's Contents Manager, then pick the version in a
container's FEXCore Version setting. The pack leaves out FEXOfflineCompiler: GameNative reads its presence as
support for the gn series' code-map capture, which upstream FEX lacks, so code caching stays off with these builds.

Patches:

- `0001-wow64-log-debug-register-use.patch`: logs every change of the x86 debug registers (Dr0-Dr3, Dr7) or the trap
  flag that a 32-bit program makes through its thread context, and every breakpoint or single-step exception FEX
  raises. Lines start with `gn-dbg:` in the Wine log (Wine debug logging on). Upstream FEX 2611 only implements
  instruction breakpoints; this shows which kind a program such as Plutonium's bootstrapper actually uses.
