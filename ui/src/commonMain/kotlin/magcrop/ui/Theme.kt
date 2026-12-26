package magcrop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Material 3 Expressive, with colours from the wallpaper where the system provides them. */
@Composable
fun MagCropTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = systemColorScheme(dark) ?: if (dark) darkColorScheme() else expressiveLightColorScheme()
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
}

/** An icon on a Material shape that springs into place when it appears. */
@Composable
fun HeroShape(icon: DrawableResource, polygon: RoundedPolygon, size: Dp, container: Color, content: Color) {
    val entrance = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) { entrance.animateTo(1f, spec) }
    Box(Modifier.size(size), Alignment.Center) {
        val shape = polygon.toShape()
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    scaleX = 0.5f + entrance.value / 2
                    scaleY = scaleX
                    rotationZ = (entrance.value - 1f) * 120f
                }
                .background(container, shape),
        )
        Icon(painterResource(icon), null, Modifier.size(size * HERO_ICON_SHARE), tint = content)
    }
}

/** The main action of a screen. */
@Composable
fun PrimaryAction(text: String, onClick: () -> Unit, enabled: Boolean = true, icon: DrawableResource? = null) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(
        onClick,
        ButtonDefaults.shapesFor(height),
        Modifier.fillMaxWidth().heightIn(height),
        enabled,
        contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) { ActionLabel(text, icon, height) }
}

@Composable
fun SecondaryAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    val height = ButtonDefaults.MediumContainerHeight
    FilledTonalButton(
        onClick,
        ButtonDefaults.shapesFor(height),
        Modifier.fillMaxWidth().heightIn(height),
        enabled,
        contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) { ActionLabel(text, null, height) }
}

@Composable
private fun RowScope.ActionLabel(text: String, icon: DrawableResource?, height: Dp) {
    if (icon != null) {
        Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
        Spacer(Modifier.size(8.dp))
    }
    Text(text, style = ButtonDefaults.textStyleFor(height))
}
