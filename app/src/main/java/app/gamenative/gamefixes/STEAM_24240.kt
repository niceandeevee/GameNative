package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * PAYDAY: The Heist (Steam)
 *
 * Ready for the DAHM mod loader (dinput8.dll + pdthhook.dll beside the exe, Lua mods under mods/).
 * - "Enable mod loaders": without it no dinput8=n,b override is added, Wine loads its builtin
 *   dinput8 and DAHM never starts.
 * - The Visual C++ 2015-2022 runtime: dinput8.dll and pdthhook.dll are built against MSVCP140/VCRUNTIME140.
 * - A realistic post-processing stack, set once (later changes in the container settings are kept):
 *   SMAA, qUINT MXAO ambient occlusion (depth), then prod80 bloom, filmic tonemap, contrast/saturation
 *   and sharpening. The shader files come from the user's (Download/)GameNative/reshade/Shaders (1_qUINT/,
 *   2_prod80/) with values in GameNative/reshade/settings/STEAM_24240.conf; until they are copied
 *   only SMAA runs.
 */
val STEAM_Fix_24240: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "24240",
    fixes = listOf(
        ContainerSettingDefaultFix.loadMods(true),
        ContainerSettingDefaultFix.winComponent("vcrun2022", "1"),
        ContainerSettingDefaultFix.vkbasaltEffects(PDTH_REALISTIC_EFFECTS),
    ),
)

/** SMAA, then ambient occlusion before the colour work, in the order they run. */
const val PDTH_REALISTIC_EFFECTS =
    "smaa," +
        "user/1_qUINT/qUINT_mxao.fx," +
        "user/2_prod80/PD80_02_Bloom.fx," +
        "user/2_prod80/PD80_03_Filmic_Adaptation.fx," +
        "user/2_prod80/PD80_04_Contrast_Brightness_Saturation.fx," +
        "user/2_prod80/PD80_05_Sharpening.fx"
