package app.gamenative.ui.component.dialog

import app.gamenative.ui.component.ValueSlider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gamenative.R
import app.gamenative.ui.theme.settingsTileColorsAlt
import com.alorma.compose.settings.ui.SettingsGroup
import app.gamenative.ui.component.settings.SettingsSwitch
import kotlin.math.roundToInt

@Composable
fun ControllerTabContent(state: ContainerConfigState, default: Boolean) {
    val config = state.config.value

    SettingsGroup() {
        if (!default) {
            SettingsSwitch(
                colors = settingsTileColorsAlt(),
                title = { Text(text = stringResource(R.string.use_sdl_api)) },
                state = config.sdlControllerAPI,
                onCheckedChange = { state.config.value = config.copy(sdlControllerAPI = it) },
            )
        }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.enable_xinput_api)) },
            state = config.enableXInput,
            onCheckedChange = { state.config.value = config.copy(enableXInput = it) },
        )
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.enable_directinput_api)) },
            state = config.enableDInput,
            onCheckedChange = { state.config.value = config.copy(enableDInput = it) },
        )
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(text = stringResource(R.string.vibration_intensity))
            ValueSlider(
                value = state.vibrationIntensity.value.toFloat(),
                onValueChange = { newValue ->
                    val clamped = newValue.roundToInt().coerceIn(0, 100)
                    state.vibrationIntensity.value = clamped
                    state.config.value = config.copy(vibrationIntensity = clamped)
                },
                valueRange = 0f..100f,
            )
            Text(text = "${state.vibrationIntensity.value}%")
        }
    }
}
