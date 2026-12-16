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

## Components
- vkBasalt fork: `app/src/main/cpp/vkbasalt` → `jniLibs/arm64-v8a/libvkbasalt_gn.so` (checked in; rebuild with
  `ANDROID_NDK_HOME=/opt/android-sdk/ndk/27.3.13750724 bash build-android.sh`, note the new sha).
  Design and log format: `GAMENATIVE.md`. Host test build: cmake/ninja + `test/cleartest.cpp` on lavapipe,
  env switches GN_SEC, GN_INTERLEAVE, GN_MSAA, GN_NOCLEAR, GN_MT, GN_LAZY, GN_QUERY, GN_MULTI (GN_QUERY rpmid
  reads CLEARED by design). Expected result: SCENE-DEPTH (left=64 right=191).
- vkBasalt.log depth reports (first present, then every 300 up to 6, then every 3600 and after each depth change, max 20): per candidate passes/draws/verts/
  clears/copies; "frame map" lists every pass of the frame (flags 1 = executed from secondaries).
- Download engine: Rust `app/src/main/cpp/gn-download/rust` → `libgndownload.so` (not checked in; built by
  `tools/build-gn-download.sh`).
- Logs: Settings > Debug > save app logs = logcat + previous native crash/ANR tombstone (AppExitRecorder) +
  last launch setup + Steam container logs + Wine log tail. The crash-file screen only catches Java crashes;
  native crashes (SIGILL/SIGSEGV) show up only in that export.
- Container creation: `ContainerUtils.createOrReuseContainer` (locked); default Proton
  `proton-11.0-3-arm64ec-2`, installed on demand or falls back to newest installed arm64ec Proton.

## Black Ops II (STEAM_212910)
- t6zm.exe, D3D11 via DXVK 2.7.1-gplasync, real Steam through the prebuilt `steamhost`, X11.
- Two 1280x720 depth buffers: format 129 (D24S8, scene) and 130 (D32S8, menus/other); never clears depth;
  in a match the scene depth is fmt 130 and REVERSED (clears to 0.0); 129 is menus/HUD. Single-sample. #169 sets IS_REVERSED=1 in the user settings file.
- User effects chain: smaa, RemoveTint, Glamarye fake GI, DepthHaze, qUINT lightroom, MXAO, qUINT sharp;
  defines `RESHADE_DEPTH_INPUT_IS_REVERSED=0,MXAO_SMOOTHNORMALS=1`. Don't disable effects to "fix" bugs.
- Depth fixes so far: #158 MSAA resolve (not BO2's issue), #159 refresh copy every frame, #160 frame map,
  #162 per-secondary draw counting (DXVK begins its upload buffer mid-secondary).
- Connect problem: in the one working run the game did an api.steampowered lookup ~12 s after launch and
  Steam fetched clientconfig right before launch; failing runs show neither. No GameNative-side cause found yet.

## Open items
- BO2 depth effects: fixed (#169, reversed depth). Effects were too mild to see; #170 writes stronger values once (preset realistic-v2) for BO2 and PAYDAY.
- Current vkBasalt lib sha256: b3d408c7d27f8868e9a0359893ba4f5f84160b3e510c5e4a2466d4bcdf940230
- BO2 connect: Demonware auth (185.34.107.28:3074) resets when the game connects ~0.5 s after resolving it; the working run connected 3.5 s after. #168 timed from process start and never triggered (FEX/Wine start the process seconds earlier); #171 holds 3074 connects until 5 s after the first *.demonware.net lookup. Unproven theory: look for "holding Demonware" in the export.
