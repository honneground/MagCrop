package magcrop.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import magcrop.ui.resources.*

/** The crop icon takes this share of the shape. */
internal const val HERO_ICON_SHARE = 0.4f

/** The two corners of the crop icon on a grid of 24 units, the same as in ic_crop. */
internal const val LOWER_LEFT_CORNER = "M7,2 V15 A2,2 0 0 0 9,17 H22"
internal const val UPPER_RIGHT_CORNER = "M17,22 V9 A2,2 0 0 0 15,7 H2"
internal const val ICON_GRID = 24f

/** One beat of the animation while images are opened. It ends one notch of the shape further, so it repeats without a jump. */
internal const val BEAT_MILLIS = 1200

/** At [millis], the shape is turned by [degrees] and the corners are [gap] units of the icon away from their place. */
internal class BeatFrame(val millis: Int, val degrees: Float, val gap: Float)

internal val BeatFrames = listOf(
    BeatFrame(0, 0f, 0f),
    // The corners part slowly, snap together with a little too much force, and that pushes the shape on.
    BeatFrame(560, 12f, 3f),
    BeatFrame(760, 45f, -0.8f),
    BeatFrame(940, 40f, 0f),
    BeatFrame(BEAT_MILLIS, 40f, 0f),
)

/** The easing between all frames, as in CSS. */
internal val BeatEasing = listOf(0.4f, 0f, 0.2f, 1f)

internal val HeroPolygon = MaterialShapes.Cookie9Sided

/** The middle of the notches, which is a little beside the middle of the bounds. */
internal val HeroPivot = HeroPolygon.calculateBounds().let { (left, top, right, bottom) ->
    Offset(0.5f + HeroPolygon.centerX - (left + right) / 2, 0.5f + HeroPolygon.centerY - (top + bottom) / 2)
}

/** The symbol of the app. While [busy], its own parts move to show that images are being opened. */
@Composable
fun CropHero(size: Dp, busy: Boolean) {
    val colors = MaterialTheme.colorScheme
    if (busy) BusyHero(size, colors.primaryContainer, colors.onPrimaryContainer)
    else HeroShape(Res.drawable.ic_crop, HeroPolygon, size, colors.primaryContainer, colors.onPrimaryContainer)
}

/** Has to keep moving while images are decoded. */
@Composable
internal expect fun BusyHero(size: Dp, container: Color, content: Color)

/** For platforms that decode images on another thread. */
@Composable
internal fun ComposeBusyHero(size: Dp, container: Color, content: Color) {
    val transition = rememberInfiniteTransition()
    val degrees by transition.beat { it.degrees }
    val gap by transition.beat { it.gap }
    val corners = remember { listOf(LOWER_LEFT_CORNER, UPPER_RIGHT_CORNER).map { PathParser().parsePathString(it).toPath() } }
    Box(Modifier.size(size), Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(HeroPivot.x, HeroPivot.y)
                    rotationZ = degrees
                }
                .background(container, HeroPolygon.toShape()),
        )
        Canvas(Modifier.size(size * HERO_ICON_SHARE)) {
            corners.forEachIndexed { index, corner ->
                val shift = if (index == 0) gap else -gap
                withTransform({
                    scale(this@Canvas.size.width / ICON_GRID, this@Canvas.size.height / ICON_GRID, Offset.Zero)
                    translate(-shift, shift)
                }) { drawPath(corner, content, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
        }
    }
}

@Composable
private fun InfiniteTransition.beat(value: (BeatFrame) -> Float): State<Float> {
    val (a, b, c, d) = BeatEasing
    return animateFloat(
        value(BeatFrames.first()),
        value(BeatFrames.last()),
        infiniteRepeatable(
            keyframes {
                durationMillis = BEAT_MILLIS
                for (frame in BeatFrames) value(frame) at frame.millis using CubicBezierEasing(a, b, c, d)
            },
        ),
    )
}
