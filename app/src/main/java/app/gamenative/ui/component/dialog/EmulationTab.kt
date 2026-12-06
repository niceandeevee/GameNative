package app.gamenative.ui.component.dialog

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.gamenative.R
import app.gamenative.ui.component.settings.SettingsListDropdown
import app.gamenative.ui.theme.settingsTileColors
import com.alorma.compose.settings.ui.SettingsGroup
import com.winlator.contents.ContentProfile

/** FEX is the only emulator: it runs both 64-bit and 32-bit x86 code under arm64ec Wine. */
@Composable
fun EmulationTabContent(state: ContainerConfigState) {
    val config = state.config.value

    SettingsGroup() {
        val fexcoreIndex = state.fexcoreOptions.ids.indexOfFirst { it == config.fexcoreVersion }.coerceAtLeast(0)
        SettingsListDropdown(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.fexcore_version)) },
            value = fexcoreIndex,
            items = state.fexcoreOptions.labels,
            itemMuted = state.fexcoreOptions.muted,
            onItemSelected = { idx ->
                val selectedId = state.fexcoreOptions.ids.getOrNull(idx).orEmpty()
                val isManifestNotInstalled = state.fexcoreOptions.muted.getOrNull(idx) == true
                val manifestEntry = state.fexcoreManifestById[selectedId]
                if (isManifestNotInstalled && manifestEntry != null) {
                    state.launchManifestContentInstall(
                        manifestEntry,
                        ContentProfile.ContentType.CONTENT_TYPE_FEXCORE,
                    ) {
                        state.config.value = config.copy(fexcoreVersion = selectedId)
                    }
                    return@SettingsListDropdown
                }
                state.config.value = config.copy(fexcoreVersion = selectedId.ifEmpty { state.fexcoreOptions.labels[idx] })
            },
        )
        SettingsListDropdown(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.fexcore_preset)) },
            value = state.fexcorePresets.indexOfFirst { it.id == config.fexcorePreset }.coerceAtLeast(0),
            items = state.fexcorePresets.map { it.name },
            onItemSelected = {
                state.config.value = config.copy(fexcorePreset = state.fexcorePresets[it].id)
            },
        )
    }
}
