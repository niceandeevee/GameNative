package app.gamenative.gamefixes

import app.gamenative.data.GameSource
import com.winlator.container.Container
import com.winlator.fexcore.FEXCorePreset

/**
 * Battle.net launcher (custom game), from its setup on. Set once; a later choice stays.
 *
 * - X11: gamescope shows only the launcher's own picture, so the mouse no longer lines up with it.
 * - Compatibility preset: the launcher ended with a broken exception stack right after signing in on a preset
 *   without checks for self-modifying code.
 */
val CUSTOM_GAME_Fixes_BattleNet: Array<KeyedGameFix> =
    listOf("battle.net.exe", "battle.net launcher.exe", "battle.net-setup.exe").map { exe ->
        KeyedCompositeGameFix(
            gameSource = GameSource.CUSTOM_GAME,
            gameId = exe,
            fixes = listOf(
                ContainerSettingDefaultFix.displayServer(Container.DISPLAY_SERVER_X11),
                ContainerSettingDefaultFix.fexCorePreset(FEXCorePreset.COMPATIBILITY),
            ),
        )
    }.toTypedArray()
