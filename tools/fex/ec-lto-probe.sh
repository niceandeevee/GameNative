#!/bin/bash
# Diagnostic for ARM64EC + LTO with llvm-mingw: links a small DLL that uses the same kinds of library symbols
# FEXCore's LTO link lost (libc++ mutex/filesystem, a CRT import), under several variants, and prints which link.
# Run by build-fex.yml when its probe input is set; prints only, never fails the job.
set -u
work="$(mktemp -d)"
cd "$work"
cxx=arm64ec-w64-mingw32-clang++
$cxx --version | head -1
cat > t.cpp <<'EOF'
#include <mutex>
#include <filesystem>
#include <io.h>
static std::mutex m;
extern "C" __declspec(dllexport) int probe(const char *p) {
    std::lock_guard<std::mutex> g(m);
    return (int)std::filesystem::exists(p) + _access(p, 0);
}
EOF
cat > keep.cpp <<'EOF'
#include <mutex>
#include <filesystem>
#include <io.h>
// Never called; its references load the archive members before LTO runs.
extern "C" void gn_keep(const char *p) { std::mutex m; m.lock(); m.unlock(); (void)std::filesystem::exists(p); (void)_access(p, 0); }
EOF
try() {
    local name="$1"; shift
    if out=$("$@" 2>&1); then echo "PROBE $name: OK"; else echo "PROBE $name: FAIL"; echo "$out" | grep -m6 "error"; fi
}
try nolto        $cxx -O2 -shared -static t.cpp -o a.dll
try thin         $cxx -O2 -flto=thin -shared -static t.cpp -o b.dll
try full         $cxx -O2 -flto=full -shared -static t.cpp -o c.dll
try full_dynamic $cxx -O2 -flto=full -shared t.cpp -o d.dll
try full_exe     $cxx -O2 -flto=full -static -Dprobe=main_probe t.cpp -Wl,--entry=main_probe -nostartfiles -o e.exe
$cxx -O2 -c keep.cpp -o keep.o
try full_keepobj $cxx -O2 -flto=full -shared -static t.cpp keep.o -o f.dll
try full_wholeac $cxx -O2 -flto=full -shared -static t.cpp -Wl,--whole-archive -lc++ -Wl,--no-whole-archive -o g.dll
lib=$($cxx -print-file-name=libc++.a)
echo "libc++: $lib"
llvm-nm -A "$lib" 2>/dev/null | grep -m6 "lock@mutex@__1@std" || true
$cxx -O2 -flto=full -c t.cpp -o t.bc.o
echo "bitcode undefined:"; llvm-nm -u t.bc.o | head -20
$cxx -O2 -c t.cpp -o t.o
echo "object undefined:"; llvm-nm -u t.o | head -20
exit 0
