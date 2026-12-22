package app.gamenative.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp

/**
 * A one- or two-line [ListItem] laid out with the baseline list metrics: square corners, 16dp side
 * padding, 8dp top and bottom padding, content centred vertically, a 16dp gap on each side of the
 * headline, and leading and trailing controls that keep the caller's touch-target size and (for
 * leading content) text style.
 *
 * The current [ListItem] uses a 12dp gap, 10dp top and bottom padding, rounded corners and shrinks
 * the touch target of the controls next to the headline; this puts those back so rows look and
 * respond to taps as they did. Not for three-line items, which the baseline spec pads by 12dp.
 */
@Composable
fun BaselineListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    supportingContent: @Composable (() -> Unit)? = null,
    leadingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
    colors: ListItemColors = ListItemDefaults.colors(),
) {
    val touchTargetSize = LocalMinimumInteractiveComponentSize.current
    val textStyle = LocalTextStyle.current
    ListItem(
        modifier = modifier,
        leadingContent = leadingContent?.let { content ->
            {
                CompositionLocalProvider(
                    LocalMinimumInteractiveComponentSize provides touchTargetSize,
                    LocalTextStyle provides textStyle,
                ) {
                    Box(Modifier.padding(end = ExtraHeadlineGap)) { content() }
                }
            }
        },
        trailingContent = trailingContent?.let { content ->
            {
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides touchTargetSize) {
                    Box(Modifier.padding(start = ExtraHeadlineGap)) { content() }
                }
            }
        },
        supportingContent = supportingContent,
        verticalAlignment = Alignment.CenterVertically,
        shapes = ListItemDefaults.shapes(shape = RectangleShape),
        colors = colors,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        content = headlineContent,
    )
}

/** What the 12dp gap [ListItem] leaves beside the headline needs to reach the baseline 16dp. */
private val ExtraHeadlineGap = 4.dp
