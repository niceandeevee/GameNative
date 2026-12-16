package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * PAYDAY: The Heist (Steam)
 *
 * Ready for the DAHM mod loader (dinput8.dll + pdthhook.dll beside the exe, Lua mods under mods/).
 * - "Enable mod loaders": without it no dinput8=n,b override is added, Wine loads its builtin
 *   dinput8 and DAHM never starts.
 * - The Visual C++ 2015-2022 runtime: dinput8.dll and pdthhook.dll are built against MSVCP140/VCRUNTIME140.
 * - A realistic post-processing stack, set once (later changes in the container settings are kept;
 *   a changed preset is applied once more): SMAA, Daodan RemoveTint (auto white balance), Glamarye
 *   fake GI / bounce light, OtisFX DepthHaze (aerial perspective), qUINT Lightroom (grading), qUINT
 *   MXAO (ambient occlusion) and qUINT DELC sharpen. No camera artifacts (grain, flare, chromatic
 *   aberration, vignette). The game already renders its own bloom and tonemapping, so prod80 Bloom
 *   and Filmic Adaptation are left out: Filmic's curve runs on the finished (gamma) image and its
 *   toe grows with scene brightness, which darkened shadows by 40-50% and crushed a third of a lit
 *   interior to pure black on device. The shader files come from the
 *   user's (Download/)GameNative/reshade/Shaders (folder prefixes set the run order), with values in
 *   GameNative/reshade/settings/STEAM_24240.conf; effects whose files are missing are skipped.
 */
val STEAM_Fix_24240: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "24240",
    fixes = listOf(
        ContainerSettingDefaultFix.loadMods(true),
        ContainerSettingDefaultFix.winComponent("vcrun2022", "1"),
        ContainerSettingDefaultFix.vkbasaltEffects(PDTH_REALISTIC_EFFECTS),
        ReshadeSettingsPresetFix("realistic-v5", REALISTIC_EFFECT_VALUES),
    ),
)

/** In run order (the folder prefixes sort them this way in the effects list). */
const val PDTH_REALISTIC_EFFECTS =
    "smaa," +
        "user/0_Daodan/RemoveTint.fx," +
        "user/1_Glamarye/Glamayre_Fast_Effects.fx#Glamarye_Fast_Effects_with_Fake_GI," +
        "user/1_OtisFX/DepthHaze.fx," +
        "user/1_qUINT/qUINT_bloom.fx," +
        "user/1_qUINT/qUINT_deband.fx," +
        "user/1_qUINT/qUINT_dof.fx," +
        "user/1_qUINT/qUINT_lightroom.fx," +
        "user/1_qUINT/qUINT_mxao.fx," +
        "user/1_qUINT/qUINT_sharp.fx," +
        "user/1_qUINT/qUINT_ssr.fx"
