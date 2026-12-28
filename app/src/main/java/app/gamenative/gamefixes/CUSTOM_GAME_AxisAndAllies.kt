package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * Axis & Allies (TimeGate, 2004; custom game, AA.exe)
 *
 * The game takes video memory until it is refused more. DXVK doesn't refuse by default, so on 2026-12-27 it held 5 GB
 * within 5 seconds and Android ended the app for lack of memory. DXVK's own list has the same option for Kohan II.
 * With it, video memory ends at the size reported to the game: 512 MB, four times what a card had when it came out.
 *
 * While loading, it measures each of the 65,531 characters in four fonts. Almost none are in its fonts, and finding
 * another font for each took 26 of its 37 seconds of loading: WINE_GDIPLUS_NO_FALLBACK_FONTS (our Proton patch 0030)
 * leaves that out. Its animated cursor used up all files the app may have open within 5 minutes, which froze the
 * picture, so gamescope paints the cursor instead.
 */
val CUSTOM_GAME_Fix_AxisAndAllies: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.CUSTOM_GAME,
    gameId = "aa.exe",
    fixes = listOf(
        DxWrapperDefaultFix("dxvk", mapOf("maxDeviceMemory" to "512")),
        WineEnvVarFix(mapOf("DXVK_CONFIG" to "d3d9.memoryTrackTest=True", "WINE_GDIPLUS_NO_FALLBACK_FONTS" to "1")),
        ContainerSettingDefaultFix.gamescopeCompositeCursor(true),
    ),
)
