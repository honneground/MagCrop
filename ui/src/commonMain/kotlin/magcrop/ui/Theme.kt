package magcrop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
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
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamicColorScheme
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Whether the app is dark, by the choice of the user or else of the system. */
@Composable
fun AppSettings.isDark() = when (theme) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/** The colours of Material 3 Expressive that belong to [accent]. */
@Composable
internal fun colorsOf(accent: Accent, dark: Boolean): ColorScheme {
    val system = if (accent == Accent.SYSTEM) systemColorScheme(dark) else null
    return system ?: remember(accent, dark) {
        when {
            accent.seed != null -> dynamicColorScheme(Color(accent.seed), dark, specVersion = ColorSpec.SpecVersion.SPEC_2025)
            dark -> darkColorScheme()
            else -> expressiveLightColorScheme()
        }
    }
}

/** Material 3 Expressive in the colours the user has chosen. */
@Composable
fun MagCropTheme(settings: AppSettings = remember { AppSettings() }, content: @Composable () -> Unit) =
    FadingLook(settings.accent to settings.isDark()) { (accent, dark) -> MaterialExpressiveTheme(colorsOf(accent, dark), MotionScheme.expressive(), content = content) }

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
        Icon(painterResource(icon), null, Modifier.size(size * 0.4f), tint = content)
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
    ) { ActionLabel(text, icon, busy = false, height) }
}

/** While [busy], a moving shape takes the place of the icon, and the button does nothing. */
@Composable
fun SecondaryAction(text: String, onClick: () -> Unit, enabled: Boolean = true, icon: DrawableResource? = null, busy: Boolean = false) {
    val height = ButtonDefaults.MediumContainerHeight
    FilledTonalButton(
        { if (!busy) onClick() },
        ButtonDefaults.shapesFor(height),
        Modifier.fillMaxWidth().heightIn(height),
        enabled,
        contentPadding = ButtonDefaults.contentPaddingFor(height),
    ) { ActionLabel(text, icon, busy, height) }
}

@Composable
private fun ActionLabel(text: String, icon: DrawableResource?, busy: Boolean, height: Dp) =
    Swap(Triple(text, icon, busy), key = { if (it.first.isEmpty()) "" else it }) { (text, icon, busy) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                // Larger than an icon, but it must not make the button higher.
                LoadingIndicator(Modifier.size(32.dp, ButtonDefaults.iconSizeFor(height)).requiredSize(32.dp), LocalContentColor.current)
                Spacer(Modifier.size(8.dp))
            }
            if (icon != null) {
                Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
                Spacer(Modifier.size(8.dp))
            }
            Text(text, style = ButtonDefaults.textStyleFor(height))
        }
    }
