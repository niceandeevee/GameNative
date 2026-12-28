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
  `ANDROID_NDK_HOME=/opt/android-sdk/ndk/30.0.16248370 bash build-android.sh`, note the new sha).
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
- Connect problem: see Open items (home network blocks Demonware).

## Open items
- BO2/PAYDAY effects: preset values written once per version by ReshadeSettingsPresetFix (realistic-v5: + qUINT deband, no DOF (user dislikes it); + DH_UBER_RT from user/2_Dh (user-downloaded, GI+AO, bSSR off; needs Reshade.fxh, which the app now stages into the user Shaders root under both spellings); v6: bloom 0.5, haze 0.2 (v5 looked washed out); v7: DH iGI/iAO/iSSRFrameAccu 3 (no motion vectors: defaults ghosted when moving), DH GI/AO raised (fGIFinalMerging 1.6, fGIBounce 0.6, fGIDarkAmplify 0.3, fGILightMerging 0.3, fSaturationBoost 0.2, fAOMultiplier 1.5, fAOPow 1.3), MXAO 2.5, SSIL 2.0, SSR 0.8, lightroom contrast/vibrance 0.3, sharp 0.6 (bloom/haze kept low: higher washed out); v8 (v7 too dark/blotchy/grainy): MXAO 1.2, DH AO 0.8 pow 1.0, DH dark amplify 0.15, GI merge 1.3, accu 6, contrast 0.15, sharp 0.45, SSIL 1.5; + qUINT SSR, qUINT bloom (no adaptation), BO2 MXAO_ENABLE_IL=1, sharpen 0.5). Uniform names checked against public shader sources: RemoveTint=fUIStrength, DepthHaze=EffectStrength/FogStart/FogFactor, Glamarye=gi_strength. Menus blur: DepthHaze sees an empty (far) depth there.
- Current vkBasalt lib sha256: 5eee13e0f889d7e857fb865bfa8e01ab2a39b50d6897fe25b82e820bf045e78f
- ReShade compiler fix (effect_parser.cpp): an `out`/`inout` argument is now cast back to its own type on copy-out (DH_UBER_RT passes a float to `inout int hits`; the bad OpStore made Turnip refuse 4 passes, VkResult -1, then the game crashed in vkGetSwapchainImagesKHR). A pipeline the driver refuses now throws, so that effect is skipped instead of crashing. Verified by building Mesa Turnip (main) for x86 with the freedreno noop drm-shim (FD_GPU_ID=750) and creating all 17 DH pipelines: old SPIR-V fails at vtn OpStore, fixed SPIR-V 0 failures. Harness: scratchpad fxh/ (fxc + vkt).
- BO2 connect: Demonware auth 185.34.107.28:3074 resets the TCP connect on BOTH home Wi-Fi (T-Mobile Home Internet 192.168.12.x) and mobile data (192.0.0.2 = T-Mobile 464XLAT CLAT); the one success (Dec 15) was also mobile. Likely Demonware rejecting T-Mobile NAT64/CGNAT egress, not an app bug. Fix offered: built-in VPN (app.gamenative.vpn.WarpVpn: WireGuard tunnel library + free Cloudflare WARP registration like wgcf, app uid only, up from just before Wine starts until exit; Settings > Performance "Route games through VPN"). WARP API checked live: v0a1922/reg reply shape in WarpVpnTest; enabling needs a real PATCH (X-HTTP-Method-Override -> 404). Timing holds in the DNS shim are left in.
- SWRC (STEAM_6000) "General protection fault" in RenderLevel on the first level's first frame: read of 0x10 at Engine.dll+0x1DBD6F (RenderLevel walking ULevel+0x1108, the dynamic projector list, reading FProjectorRenderInfo+0x10). AProjector::Update (Engine.dll+0x1A1470) AddUniqueItem's RenderInfo even when it is null (Attach bailed). Fix STEAM_6000.kt: BinaryPatchFix on GameData/System/Engine.dll (4,829,184 bytes) at file 0x1A14AC, 0x08->0x1A (je skips AddItem). The community fix CT.exe must sit in GameData/System (its DLL imports live there). Stock exe has Steam DRM (needs real Steam). Why Attach bails here was not pinned down: Client->Projectors is on, D3DDrv's SupportsZBIAS = RasterCaps&0x4000 and DXVK d3d8 sets ZBIAS; GetProjTexture() null is the remaining candidate. Follow-up: the first patch was skipped on device (case-sensitive path lookup; BinaryPatchFix now resolves paths ignoring case). Once applied, it still crashed in RenderLevel, so null entries reach the list by other paths. The fix now also guards every reader of ULevel+0x1108: RenderLevel (0x104DBD6C) and the second render loop (0x104B1162) drop a null entry through their own remove path (popping the two x87 constants they loaded first), and the level-cleanup refcount loop (0x104470B6) skips it. The guard code sits in .text zero padding at 0x1064FB00-0x1064FB60, with .text VirtualSize raised to 0x34F000. No relocations touch any patched byte. Scratch build script: eng/build.py. ROOT CAUSE of patches seeming ineffective: FEX code caches are keyed by name ^ (SizeOfImage<<32|TimeDateStamp) (FexImageId), so a byte patch that keeps both runs FEX's cached translation of the OLD code. The patch now also bumps the PE TimeDateStamp (file 0x118, 0x41F707BD -> 0x41F707BE). Any future BinaryPatchFix of a FEX-cached image must change the stamp too.

## Direct display and graphics defaults

- X11, Vulkan display renderer, Android 16+: a full-screen DXVK/vkd3d game's own buffer goes to SurfaceFlinger without
  the compositor's copy (`VulkanRendererScanout.cpp`, layer `presentlayer/gn_present.c`, `DirectDisplay.kt`). OpenGL and
  WineD3D games need BGRA and stay on the compositor. Log tag `Winlator_Direct`. `GN_DIRECT_DISPLAY=0` turns it off.
- Only swapchains made by the layer (five images, overlay usage) may go direct: a displayed buffer is handed back only
  once another replaces it, so a one-image swapchain ("immediate" reports a maximum of 1) would freeze the game.
- The downloaded "Wrapper" driver ends the game ("unsupported format", wsi_common_android.c:313) when asked for an RGBA
  swapchain. `tools/wrapper/build.sh` rebuilds the same commit with RGBA support (and LTO) as the asset
  `graphics_driver/wrapper-gn.tzst`, unpacked over the downloaded one. The layer asks for RGBA only when the loaded
  wrapper exports `gn_wrapper_rgba_swapchain`; Wrapper-v2, -leegao and -legacy keep BGRA and the compositor.
- gamescope: `GAMESCOPE_LIFTOFF_CACHE_DISABLE=1`, because it remembers a refused plane by size and position, not format.
- `GraphicsDefaultsUpdate.kt` runs once per container: DXVK below 2.6 to the default, old cache size and present mode.
- `TU_AUTOTUNE_ALGO=profiled` for every game unless the container sets it (`bandwidth` is the driver's own default).

## CPU-limited games (2026-12-23)

- `SpeedDefaultsUpdate` (once per container and once for the saved defaults; extra/pref `speedDefaultsUpdate`): Proton
  `proton-11.0-3-arm64ec-tuned-12` (containers on tuned-7 to 11 move once, `tunedProtonUpdate`), DXVK 2.6/2.7 -> `2.7.1-gplasync-arm64ec-tuned-3`, built-in FEX presets slower than
  Performance -> Performance, an "every core" CPU list -> unset. Waits for a network. Later choices stay.
  It runs on the stored container before the launch reads it, and only after the new Proton and DXVK are installed;
  a failed download leaves the container as it was. Settings changed while it waits are kept (`speedDefaultsKept`).
- Performance turns TSO off for every game. STEAM_246900 and STEAM_42740 force it back on through the environment
  (known hang and crash). A new random crash or hang: try the Intermediate preset for that game first.
- Core lists: no list = every core but the slowest cluster, now for 64-bit gamescope games too. A list the user sets,
  "every core" included, is used as it is.
- `GameThreadPriority`: the three busiest game threads run at nice -4 (reselected every 5 s, restored after),
  independent of whether ADPF accepts them.
- Proton tuned 7 (`tools/proton`): Valve experimental_11.0 of 2026-12-18 + GameNative 20261222 + our tuning.
- DXVK (`tools/dxvk`): the 32-bit DLLs drew the same image as the old ones in Wine on llvmpipe, with about 10-25% less
  CPU per draw/buffer update on x86; not measured on the phone.
- `tools/proton/patches/android/*` replace GameNative patches that no longer apply. Compare each hunk's function with
  the original's when porting: `git apply` placed the receive fast path in the send functions once, without an error.
- Proton under qemu-user in an Android 36 system image works with QEMU 11 and `QEMU_CPU=max,sve=off,sme=off,pauth-impdef=on`,
  /proc, /dev and /sys mounted in the chroot, and lib/wine's DLLs copied to system32 and syswow64. QEMU 8.2 writes `stlur`
  with a negative offset to the wrong address (wineserver's `__seq == __obj->seq` assertion). With SVE on, QEMU's signal
  return puts old values back in v0-v31 (the Linux kernel doesn't), which looks like wrong floating point results in games.

## Steam-rewritten executables, game-file log, login (2026-12-23)

- Black Ops SP and MP both crashed at the menu after the new APK (Proton tuned 7) until Verify Files. The MP verify
  replaced only `BlackOpsMP.exe` (and a user mod file, put back at launch), so the rewritten (CEG) executable is the
  suspect; what in it broke is not proven. MachineGuid is the same in the Proton prefix packs.
- `SteamCeg`: one record per game (`.steam_ceg/<appId>.json`: Proton, FEX, exe size and time), replacing the
  folder-wide `.steam_ceg_wrapped`. On a mismatch the shipped exe is restored (kept copy, else a download of just those
  files: plan field `only_paths`) and Steam rewrites it. Offline or on failure the previous exe is used.
- `GameFileLog`: changed files and versions between launch, exit and download; game processes' end and memory. In the
  exported log, which now covers the game's own processes too.
- Login: JavaSteam looked up all ~41 saved servers one by one (0.2-5.5 s); `SteamServerListProvider` doesn't. Home goes
  online in place instead of being rebuilt. Leaving the app signs out after 1 minute.

## Upstream ports (2026-12-24, upstream up to d063c65b)

- Taken: #2623, #2635 (adapted), #2664, #2667, #2670, #2604, #2644 (adapted), #2683, #2687 (parts), #2149, #2697.
- Not taken: #2633 (our vkd3d path already loads 2.6.1 for an old DXVK), #2652/#2655 (our FexCodeCaches already stops
  stalled compiles and skips them until the map grows), #2508 (WinHandler already uses loopback).

## Battle.net launcher (2026-12-26)

- Installs, then a grey window: Battle.net.exe's main thread runs out of stack inside libcef.dll in an endless loop
  (6000 rounds with an 8 MB stack). Chromium 108's `PlatformFontSkia` can't load "Tahoma" or "sans", asks for the default
  system font, and that is Tahoma again.
- Cause: `wine.inf` registers Tahoma as `tahoma.ttf` (C:\windows\Fonts, where it isn't) after Wine registered its real
  path, and Wine doesn't repair the entry. DirectWrite then has no Tahoma, which is also its only Latin fallback.
- Fix: `WineFonts.kt`, at every launch, for every container. Copying the files alone makes it worse: Wine deletes the
  registered name while the font is still listed under HKCU `Software\Wine\Fonts\External Fonts`.
- Checked with a PC build of our Wine source (same DirectWrite calls as Skia): loop before, fine after, and after
  `wineboot -u`. Confirmed on the phone: the window draws.
- Under gamescope the launcher's picture replaces the whole Wine desktop (gn-vkshim binds the swapchain to the root
  child window), while the mouse stays in desktop coordinates. X11 is right, so `CUSTOM_GAME_BattleNet.kt` sets it.
- It closed right after signing in with `Exception frame is not in stack limits` on a custom preset with
  FEX_SMCCHECKS=none. The next run got past that; which preset it used is not in the log. The same file sets Compatibility.
- The app then vanished: `AppExitRecorder` says LOW_MEMORY. Free memory went from 5700 to 820 MB in about a minute.
- Diagnostic build, no longer listed in the app: `tools/diagnostics/` and `build-proton-stacktest.yml` (manual run only).

## Memory (2026-12-26)

- The Windows build of FEX has no lazy cache loading: every process copies the whole code cache of each image it loads
  into private memory (`CodeCache.cpp`, `FinalizeCodePages`). Battle.net's caches went from 260 MB to 2469 MB because the
  maps were recorded with Multiblock off (every basic block an entry) and compiled with it on.
- `FexCodeCaches.kt`: `dropOversizedMaps` (cache over 32 MB and over 3x its image: recorded again, once per image) and
  `dropMapsWithoutMultiblock` (switching Multiblock back on). A real fix would be lazy loading in FEX itself.
- The preset editor filled in `FEX_DISABLEL2CACHE=0` and `FEX_DYNAMICL1CACHE=0`; FEX's own defaults are 1 and 1, the ones
  that use less memory. Saved custom presets keep their values.
- `GameFileLog` records private memory (RssAnon + swap) and writes a line at 1200 MB free, before Android ends the app.
- FEX now loads code cache pages when they are first used (`tools/fex/patches/0002`, `2612-full-lto-2`). Tested in
  our Proton under qemu (6000-function x86 and x64 DLL, 8 threads: same results as whole loading), not on the phone. Off: `FEX_ENABLELAZYCODECACHINGWIP=0`. Battle.net's
  three launcher programs run without caches.
- Memory reserve of 1.5 GB in the budget games see: `WRAPPER_MEMORY_RESERVE_MB` (`tools/wrapper`), and under gamescope,
  where a driver package bypasses the wrapper, `DXVK_MEMORY_RESERVE_MB` (`tools/dxvk`). 0 turns either off.
- DXVK `2.7.1-gplasync-arm64ec-tuned-2`: 64 MB chunks and fewer spare ones on unified memory.
- Video memory limit 4096 MB where none was set. Large x86 DLLs share their read-only sections between processes
  (`WINE_IMAGE_CACHE_DIR`, Proton patch 0024; `WineImageCache.java` prunes it).
- One-time moves in `SpeedDefaultsUpdate`: `tunedProtonUpdate`, `tunedDxvkUpdate`, `tunedFexUpdate`, `videoMemoryUpdate`.
- The user did not want saved custom presets changed (L2 cache off): leave them alone.

- Its window stopped after 15 minutes of downloading, with every process alive: Wine takes 5 X ids per frame drawn
  through a device context, the launcher drew 839000 frames, and a client has 2^22 ids. `XCMiscExtension` hands freed ids
  out again. `DXVKHelper.LAUNCHER_OPTIONS` limits Battle.net.exe alone to 60 frames a second.
- "Last Wine log" in a saved log can be from an earlier session: look at its date and the session's WINEDEBUG.

## Black Ops 4 (2026-12-26, never run here: no copy of the game)

- It maps gdi32.dll itself and calls into the copy (wine bug 47320). In our Proton that jumped to address 0: a copy the
  loader didn't load never got its ARM64EC dispatcher pointers. Fixed by Proton patch 0025, in tuned-9. Checked under qemu with `tools/proton/tests/self-mapped-images.c`: tests 1, 2, 14 and 15 crash
  without it and pass with it. The build workflow overwrites its release: raise VERSION_CODE before pushing tools/proton.
- Still open: reading a DLL as a plain file shows an ARM64 one (the same on Windows on ARM), and hooks written over an
  ARM64EC method found through a vtable (mmdevapi, d3d11) end in c000001d. The second is what stops the Shield client on
  another app. `hybrid_patchable` on those methods would fix it, at a small cost for every D3D call.
- `FEXCoreManager.relaxForBattleNetGames`: games started from the launcher no longer get its full Compatibility ordering.

## Battle.net in the library (2026-12-26, after upstream PR #1750)

- Code: `battlenet/`. A Battle.net game is a library item `BATTLE_NET_<id>` (id = its launch code as a number, 0 = the
  launcher). It never has a container: `BattleNetLaunch.plan` turns it into the custom game container that has
  Battle.net.exe (`BattleNetHost`) plus arguments, and that is what is launched.
- Installed games: the launcher's own `ProgramData/Battle.net/Agent/product.db`. Owned games: `account.battle.net`'s own
  page data, after signing in there in a WebView (`BattleNetAccount`; only cookies and the list are kept).
- Start: `--exec="launch <CODE>"`; install page: `--game=<uid>`. The launcher drops the request while it still signs in or
  updates, so `startWatch` asks again after 30/90/180 s until a program from the game's folder runs. The retry goes through
  `C:\windows\bnetplay.cmd`, because WinHandler messages hold 64 bytes.
- Checked under qemu with the real winhandler: the `--exec` argument arrives whole. The retry, the sign-in page and the
  games themselves have not been tried on the phone.
- Without the launcher ("Play without Battle.net"): World of Warcraft has its own sign-in. Diablo III, StarCraft II and
  Warcraft III only go by player reports, untested here.
- Only `BattleNetLaunch.plan` may write `battlenet-exe=` arguments: links and other apps can send `exec_args`, so
  `IntentLaunchManager` refuses that key and `commandFor` accepts only the launcher or a catalog program.

## Old Proton builds that could not be deleted (2026-12-26)

- `Container.basePrefix` still pointed into the old build after its game was set to a new one: that only moved at the next
  launch. The storage list now calls such a build removable, and removing it moves those containers first
  (`AppFilesInventory.moveContainersOff`), which keeps the registry merge of `refreshSkeleton`. Deleting in the Proton
  manager does the same.

## Memory (2026-12-27)

- Proton patch 0026 maps the read-only sections of Wine's DLLs from their files (`WINE_SHARE_IMAGES=0` turns it off).
  Measured before: 11 to 23 MB of private DLL copies in each process of a prefix, 106 MB over 8 processes.
- vkBasalt: one set of images for the game, then two images shared by all effects, whatever their number.
- Compositor: its swapchain is freed after 3 s of direct display and made again when it has to draw
  (`releaseIdleSwapchain`, `restoreSwapchain`).
- Battle.net exits when a game starts (`BattleNetSettings`, set once). The session then ends with the game: windows of
  other programs in that container start the exit watch too.
- `tools/gamescope-helper`: ARM64 gn-activate. The payload's x86 one is only for an x86-64 Wine.
- The library's full game list is dropped at launch and read again when the library shows (`LibraryViewModel.releaseForGame`).
- `game_files.log` has the use of the 4 GB of 32-bit games: at most, last, and once when less than 128 MB is free in
  one piece. Needs tuned-10: 32-bit programs are told by `wow64.dll` in their maps.
- Black Ops: `d3d9.textureMemory=50` (games 1 SP/MP) and `WINE_VK_MAP_HIGH=1` (all) were tried and taken out again: aiming
  stuttered in Black Ops 1, and it used at most 1300 of its 4096 MB (largest free piece 1851 MB). Not proven which part
  caused it: the first run on new builds also compiled ~14,500 shaders. Proton patch 0027 stays, off by default.
- FEX patch 0003 (`2612-full-lto-3`): 87 instead of 201 bytes of records per translated block. Links live in the block's own
  list, so a branch is only linked while its destination is in the shared block list.
- DXVK `2.7.1-gplasync-arm64ec-tuned-3` frees the RAM copies of 32-bit D3D9 games' textures (`tools/dxvk/README.md`). Test
  with 540 MB of textures in 32-bit Wine on lavapipe: 540 MB of copies before, 91 MB after loading and 3 MB after 600
  frames now, same load time, contents the same in 18 formats. Not measured in Black Ops yet: its window of mapped copies
  was full in both logs (47 of 50 MB, 101 of 100 MB), so it has more of them than that. Off: `DXVK_DROP_TEXTURE_COPIES=0`.
- vkBasalt: textures nothing reads are 1x1 and `VK_ATTACHMENT_UNUSED` (14 MB in DH_UBER_RT at 1280x720).
- `game_files.log` also has the phone's memory and our processes before the game, and a breakdown at the moment with the
  least free: app, games, helpers, Wine's memfds, whole phone, and an estimate of the GPU's. Black Ops MP started with
  2.3 GB free on 2026-12-27 against 4.9 GB the evening before, with no other app open; the cause is not known.
- First log with tuned-3 (MP, 2026-12-27 18:01): lowest 2751 MB free, from 5246 MB at the start. Black Ops ~980 MB, 11 helper
  processes 454 MB, whole phone's Shmem +144 MB (texture copies are in it), ~850 MB not identified. That log's "Wine shared
  memory 0 MB" was a bug: the server runs as `linker64`.
- High or Extra textures in Black Ops multiplayer are no longer reset at launch (`CodTextureQualityCapFix`); single player's are.
- Axis & Allies 2004 (custom game, AA.exe, 2026-12-27): Android ended the app (LOW_MEMORY) 5 s after the game started, with
  the GPU's memory at 5573 MB. It takes video memory until refused; fixed with a 512 MB limit and `d3d9.memoryTrackTest`.
  Its menu buttons were blank because Wine's GDI+ copied the DIB it was given and drew on the copy; Proton patch 0028
  (tuned-11) shares it. Reproduced and checked with the official demo. Missing fonts (GulimChe, Arial) were not the cause.
  It measures 65,531 characters in four fonts while loading (26 of 37 s on the phone); Proton patches 0029 and 0030
  (tuned-12) take the demo from 41 s to 4 s here, menus unchanged. Not yet timed on the phone.
- Every log from tuned-6 to tuned-11 says "using server-side synchronization"; stock Proton's say "using userspace ntsync".
  Our memfd region (patch 0006) failed at `flock()`, and the library kept that error, so the file wasn't tried. Fixed in
  tuned-12, not yet confirmed on the phone. `WINE_NTSYNC_MEMFD=0` uses the file, `PROTON_NO_NTSYNC=1` goes back to the server.
  With it on, Wine's services hung in about one of four starts here: a program ended while it held the library's lock.
  The lock now recovers (34 clean starts). A hang at "Starting" or a frozen game on tuned-12: test with `PROTON_NO_NTSYNC=1`.
- DXVK's own per-game memory limits hold now: with the default 4096 MB, `DXVKHelper` leaves out `d3d9.maxAvailableMemory`
  (4096 in DXVK anyway) and repeats DXVK's `dxgi.maxDeviceMemory` limits as sections in dxvk.conf.
- Axis & Allies skips its five start films: `NoIntro.rwd` and `startup/autoexec_nointro.txt` next to AA.exe (made for the
  demo, not yet checked with the full game). `GAMENATIVE_NO_HELPER_DLLS=1` takes them out.
- FEX code caches (`FexCodeCaches`): before a launch only images without a cache and with 5,000 blocks or more are built
  (25,000 in total); the rest after the session, which goes on when the app is open again. Wine's own i386 DLLs are cached
  from 64 blocks when the running Proton's file has the recorded id; Proton version, file length and time drop them.
  If a game crashes after its first session on tuned-12, turn the code cache off to test: Black Ops II's old crash with a
  cached `xinput1_3.dll` (never cached now) was not explained.
- `wine explorer.exe` still went through start.exe: Wine's loader only looks in the current folder. Now with its full path.
- A new Proton takes Mono from the base prefix of an older one (`WineMono.donorFor`) instead of running msiexec (7.7 s).
- Picture frozen, sound goes on (Axis & Allies, 2026-12-27 19:53): "Too many open files" in the app. `libgamenative_drm.so`
  (prebuilt; source: GameNative/gamenative-drm) leaves files open for every cursor image on gamescope's cursor layer, and the game's cursor is
  animated. That game now has the software cursor; for all others `GameFileLog` counts the app's open files every 5 s and
  at 1,500 more than at the start has the gamescope script (`cursorGuardLua`) switch to it. Cause: `publish_cursor` (asc.rs)
  never marks its buffers `seen_live`, so `ReusePool::retire` (scanout.rs) keeps them: also about 250 KB of GPU memory each.
- Axis & Allies ended after 39 minutes (2026-12-28 00:34): Xwayland "internal map failure", 2.6 GB free. It makes a 4 KB
  shared buffer each time a hidden cursor shows again; gamescope puts it in `g_PendingCommits` (wlserver.cpp), which only
  windows empty, so Xwayland reached the kernel's 65,530 mappings. gamescope draws the cursor from XFixes and doesn't use those.
  `GamescopePayload.stopCursorPictures` makes `xwl_seat_set_cursor` return at once, by file hash: a new payload needs a new
  hash and offset (its test fails then). Measured with the real Xwayland: 300 of 300 kept before, 0 after.
- `GameFileLog` writes every 5 minutes what the game's private memory is used for, and files, mappings and threads of the game,
  Xwayland, gamescope, wineserver and the app. AA.exe's own memory (357 MB after 6 min, 746 after 39) is not explained yet.
- Core files are off (`xconnectorpatch.c`, JNI_OnLoad; the APK takes the prebuilt `.so`, rebuild it with tools/build-lto-libs.sh): that crash left a 998 MB `core` in the game's folder.
- `d3d9.maxAvailableMemory`, which the app always passes, replaces the lower limits in DXVK's own per-game list.
- First start after a Proton update took 36 s, 18 s of it Wine's prefix update. It is skipped when source version, prefix pack, wine.inf
  and `share/wine/prefix-number` are the same (ContainerOverlayMigrator). Raise that number in the workflow when a patch changes what a
  DLL registers. That update logs 201
  "failed to create IRegistrar" (an x64 `atl100.dll` sits in system32): harmless, the prefix pack already has the 64-bit COM classes.
- `winhandler-arm64.exe` (tools/winhandler, own source) only starts plain x86/x64 programs: started from ARM64, Wine's cmd and msiexec run
  as ARM64, which batch files and x64 installers can fail on.
- Checked for Axis & Allies and left out, no gain: its own log off, model checks off, a cache of file lookups. Its lock signals already skip
  the lock.
- Emulated Wine starts (qemu-user on x86-64) need `QEMU_RESERVED_VA=0x8000000000`: without it about 1 process in 512 dies, because
  wine-preloader reserves addresses where qemu's own stack happens to be. Patch 0036 needs 0040: a child that dies early hung the start.
