package app.gamenative.ui.component.dialog

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties
import app.gamenative.ui.component.focusOnOpen

/** Which button a [FocusAlertDialog] focuses when it opens under controller or keyboard input. */
enum class DialogDefaultFocus {
    /** The dismiss button, or the confirm button when there is no dismiss button: the safe choice. */
    Dismiss,
    Confirm,

    /** The dialog content picks its own default focus. */
    None,
}

/** [AlertDialog] that focuses the button [defaultFocus] picks when it opens under controller or keyboard input. */
@Composable
fun FocusAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
    defaultFocus: DialogDefaultFocus = DialogDefaultFocus.Dismiss,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = focusSlot(confirmButton, true, defaultFocus, dismissButton != null)!!,
        modifier = modifier,
        dismissButton = focusSlot(dismissButton, false, defaultFocus, dismissButton != null),
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = containerColor,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = properties,
    )
}

/** Wraps the slot [focus] picks so its first focusable child is focused when the dialog opens. */
@Composable
private fun focusSlot(
    slot: (@Composable () -> Unit)?,
    isConfirm: Boolean,
    focus: DialogDefaultFocus,
    hasDismiss: Boolean,
): (@Composable () -> Unit)? {
    val focused = when (focus) {
        DialogDefaultFocus.Dismiss -> if (hasDismiss) !isConfirm else isConfirm
        DialogDefaultFocus.Confirm -> isConfirm
        DialogDefaultFocus.None -> false
    }
    if (slot == null || !focused) return slot
    return remember(slot) { @Composable { Box(Modifier.focusOnOpen()) { slot() } } }
}
