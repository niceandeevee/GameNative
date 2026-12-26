#!/bin/bash
# Repackages the released tuned Proton with a wow64.dll that has wow64-stack-overflow-log.patch.
# Only that DLL is compiled. It is built once without the patch first, and must match the released one's code.
# usage: build-stacktest.sh <prepared proton-wine tree> <released .wcp> <output .wcp> <llvm-mingw dir>
# The tree is proton-wine after rebase.sh, the pre patches and autogen.sh (see tools/proton/README.md).
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src=$(realpath "$1") base=$(realpath "$2") out=$(realpath -m "$3") tc=$(realpath "$4")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
export PATH="$tc/bin:$PATH"
dll=dlls/wow64/aarch64-windows/wow64.dll

cd "$src"
# the android patches build-step-arm64ec.sh applies, in its order, then ours
grep -oE '^[[:space:]]*"[A-Za-z0-9_./-]+\.patch"' build-scripts/build-step-arm64ec.sh | tr -d '" \t' | while read -r p; do
  git apply --whitespace=nowarn "android/patches/$p"
done
for p in "$here"/../proton/patches/post/*.patch; do git apply --whitespace=nowarn "$p"; done

mkdir "$work/build" "$work/pkg"
cd "$work/build"
"$src/configure" --enable-win64 --enable-archs=arm64ec,aarch64,i386 --without-x --without-gstreamer \
  --without-vulkan --without-wayland --without-freetype --disable-tests > configure.log 2>&1 \
  || { tail -n 30 configure.log; exit 1; }
build() {
  make -j"$(nproc)" aarch64_CFLAGS="-g -O2 -march=armv8.6-a+fp16 -mtune=cortex-x4" $dll > make.log 2>&1 \
    || { tail -n 30 make.log; exit 1; }
}
# the instructions, without addresses and symbol names
code() {
  llvm-objdump -d --no-show-raw-insn "$1" | grep -vE '^\s*$|^[0-9a-f]{16}|file format|^\s*\.\.\.' \
    | sed -E 's/^ *[0-9a-f]+:\s*//; s/0x18[0-9a-f]+//g; s/<[^>]*>//g; s/#-?0x[0-9a-f]+|#-?[0-9]+/#/g; s,//.*,,; s/[ \t]+$//'
}
tar -I zstd -xf "$base" -C "$work/pkg"
shipped="$work/pkg/lib/wine/aarch64-windows/wow64.dll"
build
code "$shipped" > "$work/a"; code $dll > "$work/b"
[ "$(wc -l < "$work/a")" -gt 10000 ]
cmp "$work/a" "$work/b"
echo "unpatched wow64.dll matches the released one ($(wc -l < "$work/a") instructions)"

git -C "$src" apply "$here/wow64-stack-overflow-log.patch"
touch "$src/dlls/wow64/syscall.c"
build
grep -aq 'stackdiag: overflow' $dll
llvm-strip --strip-all -o "$shipped" $dll
[ "$(head -c 80 "$shipped" | tail -c 16)" = "Wine builtin DLL" ]

cd "$work/pkg"
python3 -I - <<'P'
import json
d = json.load(open('profile.json'))
d['versionName'] = '11.0-3-arm64ec-stacktest'
d['versionCode'] = 1
d['description'] = ('Battle.net test only. Proton tuned 7 with a different wow64.dll: larger main stack for '
                    'Battle.net.exe, and a log of the calls on the stack when a 32-bit program overflows it.')
json.dump(d, open('profile.json', 'w'), indent=2)
P
sed -i 's/$/ + stacktest wow64.dll/' share/wine/build-commit
tar --owner=0 --group=0 -I 'zstd -T0 -19' -cf "$out" bin lib share prefixPack.txz profile.json
ls -l "$out"
