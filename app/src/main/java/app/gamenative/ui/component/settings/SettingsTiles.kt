package app.gamenative.ui.component.settings

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.alorma.compose.settings.ui.base.internal.LocalSettingsGroupEnabled
import com.alorma.compose.settings.ui.base.internal.SettingsTileColors
import com.alorma.compose.settings.ui.base.internal.SettingsTileDefaults
import com.alorma.compose.settings.ui.base.internal.SettingsTileScaffold

/** Settings link tile with the tile focus ring; same parameters as the library's SettingsMenuLink. */
@Composable
@NonRestartableComposable
fun SettingsMenuLink(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = LocalSettingsGroupEnabled.current,
    icon: (@Composable () -> Unit)? = null,
    subtitle: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    colors: SettingsTileColors = SettingsTileDefaults.colors(),
    tonalElevation: Dp = SettingsTileDefaults.Elevation,
    shadowElevation: Dp = SettingsTileDefaults.Elevation,
    onClick: () -> Unit,
) {
    SettingsTileScaffold(
        modifier = Modifier.settingsTileClickable(enabled, onClick).then(modifier),
        enabled = enabled,
        title = title,
        subtitle = subtitle,
        icon = icon,
        colors = colors,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        action = action,
    )
}

/** Settings switch tile with the tile focus ring; same parameters as the library's SettingsSwitch. */
@Composable
@NonRestartableComposable
fun SettingsSwitch(
    state: Boolean,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = LocalSettingsGroupEnabled.current,
    icon: @Composable (() -> Unit)? = null,
    subtitle: @Composable (() -> Unit)? = null,
    colors: SettingsTileColors = SettingsTileDefaults.colors(),
    tonalElevation: Dp = SettingsTileDefaults.Elevation,
    shadowElevation: Dp = SettingsTileDefaults.Elevation,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    SettingsTileScaffold(
        modifier = Modifier
            .toggleable(
                value = state,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { onCheckedChange(!state) },
            )
            .settingsTileRing(interactionSource)
            .then(modifier),
        enabled = enabled,
        title = title,
        subtitle = subtitle,
        icon = icon,
        colors = colors,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
    ) {
        // the tile toggles as a whole (taps on the switch included); a switch with its own handler would be a second
        // focus target inside the tile, which takes focus without the tile's ring. without a handler the switch drops
        // its touch-target size, so it is kept here and the row height stays the same
        val track = colors.actionColor(enabled)
        Switch(
            modifier = Modifier.minimumInteractiveComponentSize(),
            enabled = enabled,
            checked = state,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = track,
                checkedThumbColor = contentColorFor(track),
                disabledCheckedTrackColor = track,
                disabledCheckedThumbColor = contentColorFor(track),
            ),
        )
    }
}
