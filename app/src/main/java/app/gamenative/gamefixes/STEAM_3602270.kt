package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * Whisk (Steam)
 */
val STEAM_Fix_3602270: KeyedGameFix = KeyedSteamClientRequiredFix(
    gameSource = GameSource.STEAM,
    gameId = "3602270",
)
