package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * PAYDAY: The Heist (Steam)
 *
 * Ready for the DAHM mod loader (pdthhook.dll + Lua mods under mods/). DAHM's own dinput8.dll proxy
 * can't be used here: it loads the system dinput8 by path, and Wine on GameNative fails that second
 * dinput8 load (error 998), which aborts the game before its window appears. The GameNative package
 * loads pdthhook.dll from a binkw32.dll proxy instead (the original Bink library renamed to
 * binkw32_orig.dll), which needs no DLL override because binkw32 has no Wine builtin.
 * - The Visual C++ 2015-2022 runtime: pdthhook.dll is built against MSVCP140/VCRUNTIME140.
 */
val STEAM_Fix_24240: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "24240",
    fixes = listOf(
        ContainerSettingDefaultFix.winComponent("vcrun2022", "1"),
    ),
)
