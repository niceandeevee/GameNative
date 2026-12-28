package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * Axis & Allies (TimeGate, 2004; custom game, AA.exe)
 *
 * The game takes video memory until it is refused more. DXVK doesn't refuse by default, so on 2026-12-27 it held 5 GB
 * within 5 seconds and Android ended the app for lack of memory. DXVK's own list has the same option for Kohan II.
 * With it, video memory ends at the size reported to the game: 256 MB, twice what a card had when it came out. It fills
 * that with 1 MB textures and drops them again before its first picture, so more only costs time (512 MB: 0.12 s).
 *
 * While loading, it measures each of the 65,531 characters in four fonts. Almost none are in its fonts, and finding
 * another font for each took 26 of its 37 seconds of loading: WINE_GDIPLUS_NO_FALLBACK_FONTS (our Proton patch 0030)
 * leaves that out. Its animated cursor used up all files the app may have open within 5 minutes, which froze the
 * picture, so gamescope paints the cursor instead.
 *
 * It plays five films before its menu. The game reads every startup/autoexec*.txt in order: ours adds an archive that
 * names the game's own blank film for them. Films in the campaigns stay. GAMENATIVE_NO_HELPER_DLLS=1 takes both out.
 */
val CUSTOM_GAME_Fix_AxisAndAllies: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.CUSTOM_GAME,
    gameId = "aa.exe",
    fixes = listOf(
        DxWrapperDefaultFix("dxvk", mapOf("maxDeviceMemory" to "256")),
        WineEnvVarFix(mapOf("DXVK_CONFIG" to "d3d9.memoryTrackTest=True", "WINE_GDIPLUS_NO_FALLBACK_FONTS" to "1")),
        ContainerSettingDefaultFix.gamescopeCompositeCursor(true),
        GameDirAssetFix("gamefixes/axisandallies/NoIntro.rwd", "NoIntro.rwd", besideExecutable = true),
        GameDirAssetFix("gamefixes/axisandallies/autoexec_nointro.txt", "startup/autoexec_nointro.txt", besideExecutable = true),
    ),
)
