package app.gamenative.ui.component.settings

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import app.gamenative.ui.component.focusRing

/**
 * Click handling for a whole settings tile plus its focus ring. Nested controls in the tile are not D-pad stops of
 * their own (2D focus search skips the children of a focused node), so the tile is the node that rings.
 */
@Composable
internal fun Modifier.settingsTileClickable(enabled: Boolean, onClick: () -> Unit): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return clickable(
        interactionSource = interactionSource,
        indication = LocalIndication.current,
        enabled = enabled,
        onClick = onClick,
    ).settingsTileRing(interactionSource)
}

/**
 * The tile's focus ring, drawn on a node inset from the tile's sides so its side edges stay off the screen bezel.
 * The content after it is grown back to the tile's full width, so layout and the touch target are unchanged.
 */
@Composable
internal fun Modifier.settingsTileRing(interactionSource: MutableInteractionSource): Modifier =
    padding(horizontal = TileRingInset)
        .focusRing(interactionSource, RoundedCornerShape(8.dp), width = 2.dp)
        .outsetHorizontal(TileRingInset)

private fun Modifier.outsetHorizontal(outset: Dp): Modifier = layout { measurable, constraints ->
    val px = outset.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = 2 * px))
    layout(placeable.width - 2 * px, placeable.height) { placeable.place(-px, 0) }
}

private val TileRingInset = 6.dp

/**
 * Makes a button in a tile's action slot a D-pad stop: Right on the tile moves to it, Left moves back. [content]
 * draws the tile and puts the given modifier on a wrapper around the button. The tile sits in a plain Box here
 * because a modifier passed into a tile lands after its clickable and would bind to the tile's children instead.
 * With [hasAction] false nothing is wired (Right on a tile must not point at a requester that is not attached).
 */
@Composable
internal fun SettingsTileActionFocus(hasAction: Boolean, content: @Composable (actionModifier: Modifier) -> Unit) {
    if (!hasAction) {
        content(Modifier)
        return
    }
    val tileFocus = remember { FocusRequester() }
    val actionFocus = remember { FocusRequester() }
    Box(Modifier.focusRequester(tileFocus).focusProperties { right = actionFocus }) {
        content(Modifier.focusRequester(actionFocus).focusProperties { left = tileFocus })
    }
}
