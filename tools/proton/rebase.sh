#!/bin/bash
# Moves a GameNative/proton-wine checkout (the tag, detached) onto a newer Valve commit: Valve's tree plus
# the files GameNative added on top of BASE. Their source changes are patch files in android/patches; the
# ones that no longer apply are replaced by tools/proton/patches/android. Run inside the checkout.
# usage: rebase.sh <BASE: Valve commit the tag is built on> <VALVE: Valve commit to move to>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
base=$1 valve=$2 tag=$(git rev-parse HEAD)
git diff --binary "$base" "$tag" > /tmp/gamenative-files.diff
git checkout -q --detach "$valve"
git apply --whitespace=nowarn /tmp/gamenative-files.diff
cp -r "$here"/patches/android/. android/patches/
# already in this Valve tree
sed -i '\#"arm64ec/dlls_ntdll_cpsr_reserved_bits.patch"#d' build-scripts/build-step-arm64ec.sh
# Valve's winebuild has its own hook-safe -import thunks for ARM64EC (4d0bb52262), written as ARM64 code; these two
# patches replace them with x64 ones and remove the helper they use
sed -i '/tools_winebuild_arm64ec_x86_64_asm\.patch/d; /tools_winebuild_spec32_c_import_thunks\.patch/d' build-scripts/build-step0.sh
