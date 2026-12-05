package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * PAYDAY: The Heist (Steam)
 *
 * Ready for the DAHM mod loader (dinput8.dll + pdthhook.dll unzipped into the game folder, Lua mods
 * under mods/), which is how the game is modded since Update 23:
 * - dinput8 native-first for the game exe: Wine prefers its builtin dinput8, so the loader's proxy
 *   next to the exe would be skipped. Only the game process gets this, so Steam and the rest of the
 *   prefix keep Wine's builtin. Without the loader in the folder, the game still loads Wine's dinput8.
 * - The Visual C++ 2015-2022 runtime: pdthhook.dll and the proxy are built against MSVCP140/VCRUNTIME140.
 */
val STEAM_Fix_24240: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "24240",
    fixes = listOf(
        ContainerSettingDefaultFix.winComponent("vcrun2022", "1"),
        WineAppDefaultsFix("payday_win32_release.exe", "DllOverrides", mapOf("dinput8" to "native,builtin")),
    ),
)
