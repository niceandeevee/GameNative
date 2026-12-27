#!/bin/bash
# DXVK 2.7.1-gplasync package: native ARM64EC DLLs in system32, tuned 32-bit DLLs in syswow64.
# usage: build.sh <llvm-mingw bin dir> <output .tzst>   (needs git, meson, ninja, glslang-tools, zstd)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd) tc=$1 out=$(realpath -m "$2") work=$(mktemp -d)
git clone -q --depth 1 -b v2.7.1 --recurse-submodules --shallow-submodules https://github.com/doitsujin/dxvk.git "$work/dxvk"
git -C "$work/dxvk" apply --whitespace=nowarn "$here/dxvk-2.7.1-gplasync.patch"
git -C "$work/dxvk" apply --whitespace=nowarn "$here/dxvk-2.7.1-uma-chunks.patch"
git -C "$work/dxvk" apply --whitespace=nowarn "$here/dxvk-2.7.1-memory-reserve.patch"
git -C "$work/dxvk" apply --whitespace=nowarn "$here/dxvk-2.7.1-drop-texture-copies.patch"
build() { # <arch> <package dir> <extra meson options>
  sed "s#@TC@#$tc#" "$here/cross-$1.txt" > "$work/cross-$1.txt"
  meson setup --cross-file "$work/cross-$1.txt" --buildtype release --strip -Db_ndebug=if-release -Dbuild_id=false "${@:3}" "$work/$1" "$work/dxvk"
  ninja -C "$work/$1" > "$work/$1.log" 2>&1 || { grep -A5 "error:" "$work/$1.log" || tail -50 "$work/$1.log"; exit 1; }
  mkdir -p "$work/pkg/$2"
  cp "$work/$1"/src/{d3d8/d3d8,d3d9/d3d9,d3d10/d3d10core,d3d11/d3d11,dxgi/dxgi}.dll "$work/pkg/$2/"
}
build arm64ec system32          # no LTO: lld's ARM64EC LTO drops library members
build x86 syswow64 -Db_lto=true
(cd "$work/pkg" && tar --owner=0 --group=0 -cf - ./system32 ./syswow64) | zstd -q -19 -f -o "$out"
