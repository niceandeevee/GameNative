package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * Disgaea 5 Complete (Steam)
 *
 * - The game opens a 1280x720 window that gamescope stretches to the screen, and reads the mouse through
 *   DirectInput. The daemon cursor layer placed the pointer by the 1920x1080 session scale instead of the
 *   window's, so the visible pointer stopped about two thirds of the way across and down while the game
 *   already had it at its bottom-right corner, and menu items below that point (Settings) couldn't be
 *   reached. The composite cursor is drawn by gamescope at the window's scale.
 */
val STEAM_Fix_803600: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "803600",
    fixes = listOf(
        ContainerSettingDefaultFix.gamescopeCompositeCursor(true),
    ),
)
