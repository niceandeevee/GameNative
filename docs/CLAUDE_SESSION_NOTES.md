# Working notes for Claude sessions

Short state so a lost conversation context costs one file read, not a transcript search.

## Workflow
- Branch per change: `claude/<topic>-$(date +%s)$RANDOM` off a fresh origin/master.
- PR body sections: Description / Recording / Type of Change / Checklist.
- GitHub through `gh api` REST only (GraphQL is refused).
- Merge once CI is green and its logs have no warnings or errors. Then dispatch workflow 402144119 on master,
  download the artifact, check the sha256 of `lib/arm64-v8a/libvkbasalt_gn.so`, scan the build logs, send the APK.
- PR checks don't build `libgndownload.so`; the APK workflow does, when its cache key (Rust sources,
  `.cargo/`, `tools/build-gn-download.sh`) changes.
- Run targeted tests only. vkBasalt: lavapipe `test/cleartest.cpp` (see test/README.md).

## Preferences
- SnackbarManager, not Toast. US Central time.
- No fps cap. No Plutonium anti-tamper bypass, no BO2 fastfile signature bypass, no forced XP.
- Nothing that lengthens load times. Keep wined3d on Vulkan.
- Find causes from evidence; if a log or screenshot points to something, ask rather than search history.

## Device
- Samsung S24+ (Snapdragon 8 Gen 3, Adreno 750), Android 16, Turnip.
- Proton 11 arm64ec + FEX + gamescope, DXVK.
- SVE is disabled on this chip: native code must not be built with SVE (see gn-download `.cargo/config.toml`).

## Open items
- BO2 (STEAM_212910) depth effects: #162 counts each open secondary separately. Waiting on a
  vkBasalt.log from a Zombies match: the scene pass should show thousands of draws, and
  "depth: using" should stop flipping between formats 129 and 130.
- BO2 won't connect: #163 adds Steam's container logs to Settings > Debug > save app logs.
  Waiting on an export from a failed connect.
- Current vkBasalt lib sha256: e3c07a7351cd03506f52c262c491af7bc65b99fa3f1f7e6941ebe00136a11c29
