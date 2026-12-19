package app.gamenative.gamefixes

import app.gamenative.data.GameSource
import com.winlator.fexcore.FEXCorePreset

/**
 * STAR WARS Republic Commando (Steam)
 *
 * The first level crashed on its first frame with "General protection fault" in RenderLevel: a read
 * of address 0x10 at Engine.dll+0x1DBD6F, where RenderLevel walks ULevel's dynamic projector list
 * (ULevel+0x1108) and reads each entry's expiry time (FProjectorRenderInfo+0x10). The list can hold
 * null entries: AProjector::Update adds its RenderInfo even when AProjector::Attach never created
 * one, and with that path closed the crash still happened, so null entries come in by other paths too.
 *
 * Every loop that reads that list now checks each entry: the two render loops drop a null entry from
 * the list through their own remove-expired path (popping the two x87 constants they loaded first),
 * and the level cleanup loop skips it. The checks live in the zero padding at the end of .text, whose
 * VirtualSize is raised to the page end so the padding is part of the section. No patched byte is
 * covered by a relocation, and the DLL loads at its preferred base. The PE time stamp changes too, so
 * FEX does not reuse code it translated from the unpatched file. A render error that still happens no
 * longer ends the game: RenderLevel's exception handlers skip the frame instead of rethrowing.
 */
val STEAM_Fix_6000: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "6000",
    fixes = listOf(
        // Performance. ReduceMouseLag makes D3DDrv wait for the GPU to finish every frame (a locked back buffer),
        // which under DXVK is a full queue flush and stops the CPU and GPU from overlapping.
        // CacheSizeMegs 32 -> 128: the engine's resource cache was sized for 2005 PCs; a small one makes it
        // reload resources from disk during a level (stutter).
        // CPU (chosen by the user; the game is CPU-bound under FEX, GPU ~25% busy). Its 3D sound is mixed in
        // software by Creative's generic OpenAL (DefOpenAL32.dll), emulated x86 like the rest of the 32-bit
        // process: 16 voices instead of 32, no EAX reverb, no 3D positioning pass. Karma physics at low detail
        // with at most 2 ragdolls; no dynamic character shadows (rendered per frame); no deco layers (grass)
        // no (super-)high-detail effect actors and no decals (clipped against the world on the CPU). Shadows= also covers the quality presets, so picking one
        // in the game's menu doesn't bring them back.
        IniFileFix(
            "GameData/System/System.ini",
            mapOf(
                "ReduceMouseLag" to "False",
                "CacheSizeMegs" to "128",
                "Channels" to "16",
                "UseEAX" to "False",
                "Use3DSound" to "False",
                "PhysicsDetailLevel" to "PDL_Low",
                "MaxRagdolls" to "2",
                "Shadows" to "False",
                "DecoLayers" to "False",
                "SuperHighDetailActors" to "False",
                "HighDetailActors" to "False",
                "Decals" to "False",
                // The engine sheds optional detail by itself below this rate (was 35).
                "MinDesiredFrameRate" to "55.000000",
                // Less software mixing: half-rate samples, no pitch shifting (no resampling), no Doppler.
                "LowQualitySound" to "True",
                "DisablePitch" to "True",
                "DopplerFactor" to "0.0",
                // Coronas trace line of sight every frame; projectors are the dynamic projected textures.
                "Coronas" to "False",
                "Projectors" to "False",
                // GPU (chosen by the user, to leave room for vkBasalt/ReShade effects and the shared heat
                // budget): no film grain, blur or bloom passes (BloomQuality 0 is the Lowest preset's value),
                // normal mip selection instead of a -0.5 bias, double buffering.
                "FilmGrain" to "0",
                "BlurEnabled" to "False",
                "BloomQuality" to "0",
                "DefaultTexMipBias" to "0.0",
                "UseTripleBuffering" to "False",
            ),
        ),
        // The 2005 engine does its math on the x87 FPU; FEX's reduced (64-bit) x87 precision is far faster than
        // full 80-bit emulation, and nothing in the game depends on the extra bits.
        ContainerSettingDefaultFix.x87Precision(FEXCorePreset.X87_REDUCED),
        // TSO (x86 memory-ordering emulation) off: every guest load/store stops being an ordered ARM access.
        // The game logic runs on one thread, so this is the largest FEX speedup for it. A rare hang or crash
        // from its audio/streaming threads would point here; the user can switch the preset back.
        ContainerSettingDefaultFix.fexCorePreset(FEXCorePreset.PERFORMANCE),
        // FEX keeps the x86 code it translates in %LOCALAPPDATA%\fex-emu\DiskCache (in the prefix) and reuses it on
        // the next launch, so startup and loads don't translate the same code again (set only when the user hasn't).
        WineEnvVarFix(mapOf("FEX_DISKCACHE" to "1")),
        BinaryPatchFix(
            targetRelativePath = "GameData/System/Engine.dll",
            expectedFileLength = 4_829_184L,
            patches = listOf(
                // PE TimeDateStamp 0x41F707BD -> 0x41F707BE. FEX keys its translated-code caches by file name,
                // SizeOfImage and TimeDateStamp, so without a new stamp it kept running its cached translation
                // of the unpatched code (the crash stayed at 0x104DBD6F, inside the patched jump).
                BinaryPatch(offset = 0x118L, original = hex("bd07f741"), replacement = hex("be07f741")),
                // AProjector::Update: skip AddItem when RenderInfo is null
                BinaryPatch(offset = 0x1a14a3L, original = hex("85c98dbe8c0300007408"), replacement = hex("85c98dbe8c030000741a")),
                // .text VirtualSize 0x34ea8b -> 0x34f000 so the guard code below lies inside the section
                BinaryPatch(offset = 0x210L, original = hex("8bea3400"), replacement = hex("00f03400")),
                // guard code: RenderLevel entry null -> drop it from the list
                BinaryPatch(offset = 0x34fb00L, original = hex("000000000000000000000000000000000000000000000000"), replacement = hex("8b349185f67408dd4610e963c2e8ffddd8ddd8e9d9c2e8ff")),
                // guard code: second projector render loop entry null -> drop it
                BinaryPatch(offset = 0x34fb20L, original = hex("0000000000000000000000000000000000000000000000"), replacement = hex("85f6740add4610dfe9e93916e6ffddd8ddd8e97c16e6ff")),
                // guard code: level cleanup entry null -> skip it
                BinaryPatch(offset = 0x34fb40L, original = hex("00000000000000000000000000000000000000000000000000"), replacement = hex("8b349a85f60f848775dfffff4e040f857e75dfffe96575dfff")),
                // keep going after a render error: RenderLevel's catch(...) and catch(TCHAR*) handlers logged the
                // error and rethrew it, which ended the game. Both now point at a handler (0x1064FB80) that drops
                // the error and continues at code (0x1064FB60) that empties the x87 stack and leaves RenderLevel
                // through its own epilogue; that frame is skipped and the game runs on. The handler finds the
                // continuation PC-relatively, and the two table entries are relocated pointers, so a rebase stays right.
                BinaryPatch(offset = 0x34fb60L, original = hex("00000000000000000000000000000000000000"), replacement = hex("0f775f5e5b8b4df464890d000000008be55dc3")),
                BinaryPatch(offset = 0x34fb80L, original = hex("000000000000000000000000"), replacement = hex("e8000000005805dbffffffc3")),
                BinaryPatch(offset = 0x3b5140L, original = hex("3ee44d10"), replacement = hex("80fb6410")),
                BinaryPatch(offset = 0x3b5150L, original = hex("5be44d10"), replacement = hex("80fb6410")),
                // RenderLevel (crash site 0x104DBD6F): jump to the guard
                BinaryPatch(offset = 0x1dbd6cL, original = hex("8b3491dd4610"), replacement = hex("e98f3d170090")),
                // second projector render loop: jump to the guard
                BinaryPatch(offset = 0x1b1162L, original = hex("dd4610dfe9"), replacement = hex("e9b9e91900")),
                // level cleanup refcount loop: jump to the guard
                BinaryPatch(offset = 0x1470b6L, original = hex("8b349aff4e047514"), replacement = hex("e9858a2000909090")),
            ),
        ),
    ),
)

private fun hex(bytes: String): ByteArray = ByteArray(bytes.length / 2) { bytes.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
