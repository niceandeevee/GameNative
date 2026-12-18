package app.gamenative.ui.screen.settings

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.ui.theme.settingsTileColorsAlt
import app.gamenative.vpn.WarpVpn
import com.alorma.compose.settings.ui.SettingsGroup
import app.gamenative.ui.component.settings.SettingsSwitch

@Composable
fun SettingsGroupPerformance() {
    SettingsGroup {
        var powerControlDefaultEnabled by rememberSaveable { mutableStateOf(PrefManager.powerControlDefaultEnabled) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = powerControlDefaultEnabled,
            title = { Text(stringResource(R.string.settings_performance_power_control_title)) },
            subtitle = { Text(stringResource(R.string.settings_performance_power_control_subtitle)) },
            onCheckedChange = {
                powerControlDefaultEnabled = it
                PrefManager.powerControlDefaultEnabled = it
            },
        )

        var fexCodeCacheEnabled by rememberSaveable { mutableStateOf(PrefManager.fexCodeCacheEnabled) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = fexCodeCacheEnabled,
            title = { Text(stringResource(R.string.settings_performance_fex_code_cache_title)) },
            subtitle = { Text(stringResource(R.string.settings_performance_fex_code_cache_subtitle)) },
            onCheckedChange = {
                fexCodeCacheEnabled = it
                PrefManager.fexCodeCacheEnabled = it
            },
        )

        val context = LocalContext.current
        var gameVpn by rememberSaveable { mutableStateOf(PrefManager.gameVpn && WarpVpn.hasConsent(context)) }
        val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val granted = result.resultCode == Activity.RESULT_OK
            gameVpn = granted
            PrefManager.gameVpn = granted
        }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = gameVpn,
            title = { Text(stringResource(R.string.settings_game_vpn_title)) },
            subtitle = { Text(stringResource(R.string.settings_game_vpn_subtitle)) },
            onCheckedChange = { on ->
                val consent = if (on) VpnService.prepare(context) else null
                if (consent != null) {
                    vpnConsent.launch(consent)
                } else {
                    gameVpn = on
                    PrefManager.gameVpn = on
                }
            },
        )
    }
}
