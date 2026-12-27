package app.gamenative.gamefixes

import app.gamenative.data.GameSource
import com.winlator.container.Container

/**
 * Call of Duty: Black Ops (Steam)
 *
 * - Steam CEG protected: the emulated Steam client / Steamless never get past a black screen, and on
 *   first launch Steam must regenerate the exe ("Updating executable"), so default to the real Steam
 *   client in headless mode, the configuration known to run it.
 * - 32-bit D3D9 under WoW64, so address space is tight: use DXVK rather than WineD3D's GL -> zink
 *   chain, tested on 2.4.1-gplasync (the version isn't pinned, so another can be tried; DXVK 2.x unmaps the managed textures it isn't using, which 1.x
 *   keeps mapped in the game's 4 GB; an intro-movie crash once blamed on it went away
 *   with Verify Files, which puts Steam's executable back, see SteamCeg). Report 1 GB of VRAM (d3d9.maxAvailableMemory, which
 *   DXVK 1.x only reads from dxvk.conf) so the engine sizes its pools for a 32-bit process, and make
 *   the process large-address-aware (4 GB instead of 2 GB).
 * - X11 display server: under the gamescope session (the Adreno default) the game's Vulkan bypasses the
 *   wrapper ICD, so a 32-bit process gets memory mappings above 4 GB ("vkMapMemory2KHR returned mapping
 *   ... does not fit 32-bit pointer") and DXVK fails with "DirectX encountered an unrecoverable error".
 *   The X11 path goes through the wrapper, which places mappings for 32-bit processes.
 * - ALSA audio: right after XAudio2 opens its device through winepulse.drv the game asks for a 2.7 GB
 *   allocation (err:virtual:allocate_virtual_memory ... size aa010000, identical across runs and
 *   renderers), which a 32-bit process can't satisfy; audio init fails and the game hangs (no audio,
 *   frozen title screen). winealsa avoids the winepulse path.
 * - Wine's WMA decoder: when the title-screen music starts, the native wmadmod.dll installed by the
 *   "wmdecoder" Windows component calls mfplat.MFCreateLegacyMediaBufferOnMFMediaBuffer, which this
 *   Wine doesn't implement; the thread aborts and the game deadlocks on the title screen. wmdecoder=0
 *   restores Wine's builtin decoder.
 * - Wine's DirectSound: the native dsound.dll installed by the "directsound" Windows component failed
 *   in its DllMain on a fresh container ("DSOUND.dll" failed to initialize, c0000005), so BlackOps.exe
 *   aborted before opening a window (black screen). directsound=0 uses Wine's builtin DirectSound.
 * - Native XAudio: much of the game's audio is xWMA played through XAudio2. Wine's xaudio2_7 hands
 *   xWMA to the WMA decoder (winegstreamer), which fails on every stream here (Proton's media
 *   converter claims it; "Failed to create winegstreamer transform"), so sounds such as knife hits
 *   are silent. Microsoft's xaudio2_7 decodes xWMA itself. The "xaudio" entry also makes the
 *   component show up in the container's Win Components list, where it can be switched back.
 * - The PC version has no controller support, so a physical controller defaults to the bundled
 *   "Call of Duty (Console Layout)" profile, which maps the console layout onto keyboard/mouse.
 * - No virtual gamepad inside Wine (EVSHIM_MAX_PLAYERS=0): the game still polls XInput, and loading
 *   into a map its main thread hung while holding xinput1_3's controller lock ("controllers[0].crit
 *   wait timed out ... blocked by" the game thread), freezing and then crashing the game. The profile
 *   above drives the game through keyboard/mouse, so the game loses nothing without the pad.
 * - No 3D for WineD3D in BlackOps.exe (AppDefaults renderer=no3d): the game renders through DXVK's
 *   d3d9, but it also opens DirectDraw, which brings up WineD3D's OpenGL renderer (GL over zink)
 *   inside the 32-bit process, and while loading a map it keeps creating new GL contexts ("threaded
 *   context created" / wined3d_cs_create). Loading Ascension froze the game every time and the app
 *   stopped responding. no3d keeps DirectDraw working for its 2D/caps queries without any GL.
 * - Steam calls answered from memory (steamcache, a pass-through xinput1_3.dll placed next to the
 *   exe and loaded native for it): the game polls ISteamUser::BLoggedOn() and GetSteamID() for
 *   every UI element, each a ~3 ms pipe round trip to the real Steam client under Wine. Its main
 *   thread spent ~75% of every second waiting on them, and Create-a-Class (~50 calls per frame) ran
 *   at ~5 fps with the GPU idle. The DLL forwards all of XInput to Wine's builtins and caches those two
 *   answers (refreshed every 250 ms). With Wine debug logging off it also drops the game's
 *   OutputDebugString prints (each an exception under Wine). It also ends the game quietly if it
 *   crashes after it has shut Steam down: quitting from the menu crashed at the very end of the
 *   game's own shutdown and left a "Fatal Error" console to close. The fix puts the file back on each
 *   launch, so removing it
 *   means dropping these two lines.
 * - No Steam overlay in the game (gameoverlayrenderer disabled for the exe): it is injected into the
 *   32-bit game, hooks every graphics API by creating throwaway devices (the likely source of the
 *   DirectDraw/GL contexts above), and its UI process (gameoverlayui64) crashed on every run.
 *   It can't be opened from a touch screen anyway.
 * - Wine's fullscreen cursor grab (AppDefaults X11 Driver GrabFullscreen=Y): the game aims by reading
 *   the cursor and warping it back to the window centre every frame, from a different thread than
 *   the one that receives X pointer motion. Absolute X positions then race the warps (logs: warp
 *   683 -> motion 704 -> 683), so stick aiming jumped as steps were counted twice or lost. Wine only
 *   clips a fullscreen window inside its virtual desktop with this option; while clipped it moves
 *   the cursor from XI raw motion, relative to where the game last put it, and the X server sends no
 *   core motion during that grab (XServer.injectPointerMoveDelta).
 * - Mod files kept through Verify Files: files under gamenative_overrides/ in the game folder replace the stock
 *   file at the same path on each launch (GameDirOverrideFix).
 * - Gamescope's relative pointer for the whole session (--force-grab-cursor): under gamescope, Xwayland replaces
 *   GameNative's X server, so the X11 fix above doesn't apply there. Gamescope otherwise switches between absolute
 *   and relative pointer modes as the game hides and shows its cursor, and absolute positions race the game's
 *   per-frame recentring the same way. Kept relative, stick motion reaches Wine as relative steps only.
 *
 * Post-processing: the shared Black Ops preset (COD_REALISTIC_EFFECTS in STEAM_42700.kt), set once.
 */
val STEAM_Fix_42700: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "42700",
    fixes = listOf(
        SteamClientRequiredFix(),
        DxWrapperDefaultFix(
            "dxvk",
            // No version: the container's choice is kept (2.4.1-gplasync is what's been tested). A changed default
            // re-applies once, and every Wine change re-applies it, so a pinned version undid the player's pick.
            mapOf("async" to "1", "asyncCache" to "1", "maxDeviceMemory" to "1024"),
        ),
        // Half of DXVK's default: more of the 4 GB stays free for the game.
        DxvkConfigDefaultFix("textureMemory", "50"),
        // FEX keeps the x86 code it translates in %LOCALAPPDATA%\fex-emu\DiskCache (in the prefix) and reuses it on
        // the next launch, so startup and loads don't translate the same code again (set only when the user hasn't).
        // Mapped GPU memory goes to the top of the 4 GB, away from the game's own allocations; "0" switches it off.
        WineEnvVarFix(mapOf("WINE_LARGE_ADDRESS_AWARE" to "1", "WINE_VK_MAP_HIGH" to "1", "EVSHIM_MAX_PLAYERS" to "0", "FEX_DISKCACHE" to "1")),
        // An earlier build set d3d9.samplerAnisotropy = 16 / samplerLodBias = -0.3 here. On Adreno/Turnip that
        // filled surfaces with red and black speckles (anisotropic filtering alone already did it), so remove the
        // value from containers that still carry it; a DXVK_CONFIG the user set is kept.
        WineEnvVarRemoveFix(
            "DXVK_CONFIG",
            // The preset, and the two values tried while tracking it down (= 0 would also switch off the game's own
            // texture filtering).
            setOf("d3d9.samplerAnisotropy = 16; d3d9.samplerLodBias = -0.3", "d3d9.samplerAnisotropy = 16", "d3d9.samplerAnisotropy = 0"),
        ),
        ContainerSettingDefaultFix.displayServer(Container.DISPLAY_SERVER_X11),
        ContainerSettingDefaultFix.gamescopeForceGrabCursor(true),
        ContainerSettingDefaultFix.audioDriver("alsa"),
        ContainerSettingDefaultFix.vkbasaltEffects(COD_REALISTIC_EFFECTS),
        // D3D9 depth is not reversed, so the plain values without the reversed-depth define.
        ReshadeSettingsPresetFix("realistic-v8", REALISTIC_EFFECT_VALUES),
        ContainerSettingDefaultFix.winComponent("wmdecoder", "0"),
        ContainerSettingDefaultFix.winComponent("directsound", "0"),
        ContainerSettingDefaultFix.winComponent("xaudio", "1"),
        WineAppDefaultsFix("BlackOps.exe", "Direct3D", mapOf("renderer" to "no3d")),
        WineAppDefaultsFix("BlackOps.exe", "X11 Driver", mapOf("GrabFullscreen" to "Y")),
        WineAppDefaultsFix("BlackOps.exe", "DllOverrides", mapOf("gameoverlayrenderer" to "", "xinput1_3" to "native,builtin")),
        GameDirAssetFix("gamefixes/steamcache/xinput1_3.dll", "xinput1_3.dll"),
        // Mods that replace stock files (zm_box's zone/Common/common_zombie_patch.ff) are kept in gamenative_overrides/
        // and put back on each launch, so Verify Files or a Steam update can't silently undo them.
        GameDirOverrideFix(),
        // Plutonium (community client): its plutonium.exe is AnyCPU .NET and only starts as a 32-bit process here.
        DotNet32BitFix(
            listOf("plutonium.exe"),
            // Where plutonium.exe installs the launcher it starts next; .NET ones get the same mark.
            listOf(PLUTONIUM_DIR, "$PLUTONIUM_DIR/bin"),
        ),
        // Plutonium runs the game inside its own bootstrapper process, so the game's per-exe settings go there too.
        WineAppDefaultsFix(PLUTONIUM_BOOTSTRAPPER, "Direct3D", mapOf("renderer" to "no3d")),
        WineAppDefaultsFix(PLUTONIUM_BOOTSTRAPPER, "X11 Driver", mapOf("GrabFullscreen" to "Y")),
        WineAppDefaultsFix(PLUTONIUM_BOOTSTRAPPER, "DllOverrides", mapOf("gameoverlayrenderer" to "")),
        WpfSoftwareRenderingFix(),
        // Plutonium mod tools built on .NET 8 (e.g. the Zombies Declassified updater): CoreCLR's write-xor-execute
        // double-maps its JIT code, which crashes it under FEX ("internal error in the .NET Runtime").
        WineEnvVarFix(mapOf("DOTNET_EnableWriteXorExecute" to "0")),
        // Texture quality set by hand to Extra (and then High) froze the intro movie: back to automatic.
        CodTextureQualityCapFix(listOf("players/config.cfg", "players/config_mp.cfg")),
        ControlProfileDefaultFix("Call of Duty (Console Layout)"),
    ),
)

/**
 * The realistic stack for the Black Ops games (Black Ops, Black Ops II and their MP/Zombies builds),
 * set once per container like PAYDAY's (a changed preset is applied once more): SMAA, Daodan
 * RemoveTint (auto white balance), Glamarye fake GI / bounce light, OtisFX DepthHaze (aerial
 * perspective), qUINT Lightroom (grading), qUINT MXAO (ambient occlusion) and qUINT DELC sharpen.
 * The engines already do their own bloom and film tonemapping, so prod80 Bloom and Filmic are left
 * out; no camera artifacts either. Values live in GameNative/reshade/settings/STEAM_<appid>.conf;
 * effects whose files aren't there are skipped.
 */
const val COD_REALISTIC_EFFECTS =
    "smaa," +
        "user/0_Daodan/RemoveTint.fx," +
        "user/1_Glamarye/Glamayre_Fast_Effects.fx#Glamarye_Fast_Effects_with_Fake_GI," +
        "user/1_OtisFX/DepthHaze.fx," +
        "user/1_qUINT/qUINT_bloom.fx," +
        "user/1_qUINT/qUINT_deband.fx," +
        "user/1_qUINT/qUINT_lightroom.fx," +
        "user/1_qUINT/qUINT_mxao.fx," +
        "user/1_qUINT/qUINT_sharp.fx," +
        "user/1_qUINT/qUINT_ssr.fx," +
        "user/2_Dh/dh_uber_rt.fx"
