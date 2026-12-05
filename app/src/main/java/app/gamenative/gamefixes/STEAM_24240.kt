package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * PAYDAY: The Heist (Steam)
 *
 * Ready for the DAHM mod loader (dinput8.dll + pdthhook.dll beside the exe, Lua mods under mods/).
 * - "Enable mod loaders": without it no dinput8=n,b override is added, Wine loads its builtin
 *   dinput8 and DAHM never starts.
 * - The Visual C++ 2015-2022 runtime: dinput8.dll and pdthhook.dll are built against MSVCP140/VCRUNTIME140.
 */
val STEAM_Fix_24240: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "24240",
    fixes = listOf(
        ContainerSettingDefaultFix.loadMods(true),
        ContainerSettingDefaultFix.winComponent("vcrun2022", "1"),
    ),
)
