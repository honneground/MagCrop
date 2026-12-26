package magcrop.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Actions and lists stay readable and reachable on large screens. */
val MaxActionWidth = 480.dp
val MaxListWidth = 720.dp

/**
 * Shows [content] centred and tells it whether there is room for two panes side by side.
 *
 * Wide windows have it, and so do phones on their side, where stacking would leave no height for the image.
 */
@Composable
fun AdaptiveLayout(modifier: Modifier = Modifier, content: @Composable BoxWithConstraintsScope.(sideBySide: Boolean) -> Unit) =
    BoxWithConstraints(modifier.fillMaxSize(), Alignment.Center) { content(fitsSideBySide(maxWidth, maxHeight)) }

fun fitsSideBySide(width: Dp, height: Dp) = width >= 600.dp && width > height
