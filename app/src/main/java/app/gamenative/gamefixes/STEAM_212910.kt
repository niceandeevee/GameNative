package app.gamenative.gamefixes

import app.gamenative.data.GameSource
import com.winlator.container.Container

/**
 * Call of Duty: Black Ops II - Zombies (Steam)
 *
 * Same engine generation and the same failure mode as Call of Duty: Black Ops (see STEAM_42700):
 * a Steam CEG protected, 32-bit Direct3D title (D3D11 here) that sits on a black screen with the defaults.
 *
 * - Steam CEG protected: the emulated Steam client / Steamless never get past a black screen, so
 *   default to the real Steam client in headless mode, which regenerates the exe on first launch.
 * - 32-bit under WoW64: use DXVK, report 1 GB of VRAM (dxgi.maxDeviceMemory) so the engine sizes
 *   its pools for a 32-bit process, and make the process large-address-aware.
 * - X11 display server: the gamescope session lets a 32-bit game's Vulkan bypass the wrapper ICD
 *   and map memory above 4 GB; the X11 path goes through the wrapper, which places mappings correctly.
 * - ALSA audio, builtin DirectSound and WMA decoder, native XAudio: the native dsound.dll fails in
 *   DllMain on a fresh container (the game aborts before opening a window), winepulse triggers a
 *   2.7 GB allocation a 32-bit process can't satisfy, and Wine's WMA path deadlocks or silences audio.
 * - No 3D for WineD3D in t6zm.exe and no Steam overlay in it (overlay injection hooks every
 *   graphics API with throwaway devices and its UI process crashes).
 * - The Black Ops helper DLL (steamcache, a pass-through xinput1_3.dll next to the exe, loaded native
 *   for t6zm.exe; see STEAM_42700): quitting crashed at the end of the game's own shutdown, after it had
 *   unloaded steam.dll, and the game's crash handler then put up an error box to close. Once the game
 *   has shut Steam down, a crash ends it quietly instead; a crash while Steam is up is only logged
 *   (module, offset, thread). It also answers ISteamUser::BLoggedOn/GetSteamID from memory and drops
 *   debug prints while Wine logging is off. XInput itself is forwarded to Wine's builtins.
 *
 * Unlike Black Ops the game has controller support, so the virtual gamepad and the controller
 * profile are left at their defaults.
 *
 * Post-processing: the shared Black Ops preset (COD_REALISTIC_EFFECTS in STEAM_42700.kt), set once,
 * with RESHADE_DEPTH_INPUT_IS_REVERSED=1 in the game's reshade settings file (reversed depth).
 */
val STEAM_Fix_212910: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "212910",
    fixes = listOf(
        SteamClientRequiredFix(),
        DxWrapperDefaultFix("dxvk", mapOf("maxDeviceMemory" to "1024")),
        // FEX keeps the x86 code it translates in %LOCALAPPDATA%\fex-emu\DiskCache (in the prefix) and reuses it on
        // the next launch, so startup and loads don't translate the same code again (set only when the user hasn't).
        // Mapped GPU memory goes to the top of the 4 GB, away from the game's own allocations; "0" switches it off.
        WineEnvVarFix(mapOf("WINE_LARGE_ADDRESS_AWARE" to "1", "WINE_VK_MAP_HIGH" to "1", "FEX_DISKCACHE" to "1")),
        // An earlier build set d3d11.samplerAnisotropy = 16 / samplerLodBias = -0.3 here. On Adreno/Turnip that
        // filled surfaces with red and black speckles (anisotropic filtering alone already did it), so remove the
        // value from containers that still carry it; a DXVK_CONFIG the user set is kept.
        WineEnvVarRemoveFix(
            "DXVK_CONFIG",
            // The preset, and the two values tried while tracking it down (= 0 would also switch off the game's own
            // texture filtering).
            setOf("d3d11.samplerAnisotropy = 16; d3d11.samplerLodBias = -0.3", "d3d11.samplerAnisotropy = 16", "d3d11.samplerAnisotropy = 0"),
        ),
        ContainerSettingDefaultFix.displayServer(Container.DISPLAY_SERVER_X11),
        ContainerSettingDefaultFix.audioDriver("alsa"),
        ContainerSettingDefaultFix.vkbasaltEffects(COD_REALISTIC_EFFECTS),
        // In a match the scene depth clears to 0.0 every frame (reversed depth); the menus' buffer misled an earlier setup.
        ReshadeReversedDepthFix(),
        ReshadeSettingsPresetFix("realistic-v8", COD_REALISTIC_EFFECT_VALUES),
        ContainerSettingDefaultFix.winComponent("wmdecoder", "0"),
        ContainerSettingDefaultFix.winComponent("directsound", "0"),
        ContainerSettingDefaultFix.winComponent("xaudio", "1"),
        WineAppDefaultsFix("t6zm.exe", "Direct3D", mapOf("renderer" to "no3d")),
        WineAppDefaultsFix("t6zm.exe", "DllOverrides", mapOf("gameoverlayrenderer" to "", "xinput1_3" to "native,builtin")),
        GameDirAssetFix("gamefixes/steamcache/xinput1_3.dll", "xinput1_3.dll"),
        // Plutonium (community client): its plutonium.exe is AnyCPU .NET and only starts as a 32-bit process here.
        DotNet32BitFix(
            listOf("plutonium.exe"),
            // Where plutonium.exe installs the launcher it starts next; .NET ones get the same mark.
            listOf(PLUTONIUM_DIR, "$PLUTONIUM_DIR/bin"),
        ),
        // Plutonium runs the game inside its own bootstrapper process, so the game's per-exe settings go there too.
        WineAppDefaultsFix(PLUTONIUM_BOOTSTRAPPER, "Direct3D", mapOf("renderer" to "no3d")),
        WineAppDefaultsFix(PLUTONIUM_BOOTSTRAPPER, "DllOverrides", mapOf("gameoverlayrenderer" to "")),
        WpfSoftwareRenderingFix(),
        // Plutonium mod tools built on .NET 8 (e.g. the Zombies Declassified updater): CoreCLR's write-xor-execute
        // double-maps its JIT code, which crashes it under FEX ("internal error in the .NET Runtime").
        WineEnvVarFix(mapOf("DOTNET_EnableWriteXorExecute" to "0")),
    ),
)
