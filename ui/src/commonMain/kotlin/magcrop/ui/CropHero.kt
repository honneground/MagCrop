package magcrop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

/** The parts of the app icon on a grid of 72 units, the same as in ic_app. */
internal object AppIcon {
    const val GRID = 72f

    const val TILE = "M20,2 H52 A18,18 0 0 1 70,20 V52 A18,18 0 0 1 52,70 H20 A18,18 0 0 1 2,52 V20 A18,18 0 0 1 20,2 Z"
    const val TILE_COLOR = 0xFF5B4397

    /** The magnet stands upright around its own origin, and is then scaled, turned and moved to its place. */
    const val MAGNET = "M-20,-6 V2 A20,20 0 0 0 20,2 V-6 H8 V2 A8,8 0 0 1 -8,2 V-6 Z"
    const val MAGNET_COLOR = 0xFFFFFFFF
    const val TIPS = "M-20,-9 V-17 A3,3 0 0 1 -17,-20 H-11 A3,3 0 0 1 -8,-17 V-9 Z M8,-9 V-17 A3,3 0 0 1 11,-20 H17 A3,3 0 0 1 20,-17 V-9 Z"
    const val TIPS_COLOR = 0xFFFFB4AB
    const val MAGNET_X = 27.1f
    const val MAGNET_Y = 44.9f
    const val MAGNET_DEGREES = 45f
    const val MAGNET_SCALE = 0.76f

    const val CORNER = "M37.1,16.4 H50.6 A5,5 0 0 1 55.6,21.4 V34.9"
    const val CORNER_COLOR = 0xFFFFD8E4
    const val CORNER_WIDTH = 7.2f
}

/** One beat of the animation while images are opened. */
internal const val BEAT_MILLIS = 1200

/** At [millis], the icon has this [scale], and the magnet and the corner are [gap] units away from their place in both directions. */
internal class BeatFrame(val millis: Int, val scale: Float, val gap: Float)

internal val BeatFrames = listOf(
    BeatFrame(0, 1f, 0f),
    // The corner slips away slowly, then the magnet pulls it back with a little too much force.
    BeatFrame(560, 1f, 4.5f),
    BeatFrame(760, 0.94f, -1.2f),
    BeatFrame(940, 1f, 0f),
    BeatFrame(BEAT_MILLIS, 1f, 0f),
)

/** The easing between all frames, as in CSS. */
internal val BeatEasing = listOf(0.4f, 0f, 0.2f, 1f)

/** The icon of the app. While [busy], its own parts move to show that images are being opened. */
@Composable
fun CropHero(size: Dp, busy: Boolean) {
    if (busy) {
        BusyHero(size)
        return
    }
    val entrance = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) { entrance.animateTo(1f, spec) }
    AppIcon(size, { 0.5f + entrance.value / 2 }, { 0f })
}

/** Has to keep moving while images are decoded. */
@Composable
internal expect fun BusyHero(size: Dp)

/** For platforms that decode images on another thread. */
@Composable
internal fun ComposeBusyHero(size: Dp) {
    val transition = rememberInfiniteTransition()
    val scale by transition.beat { it.scale }
    val gap by transition.beat { it.gap }
    AppIcon(size, { scale }, { gap })
}

@Composable
private fun AppIcon(size: Dp, scale: () -> Float, gap: () -> Float) {
    val (tile, magnet, tips, corner) = remember {
        listOf(AppIcon.TILE, AppIcon.MAGNET, AppIcon.TIPS, AppIcon.CORNER).map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(
        Modifier.size(size).graphicsLayer {
            scaleX = scale()
            scaleY = scaleX
        },
    ) {
        val unit = this.size.width / AppIcon.GRID
        withTransform({ scale(unit, unit, Offset.Zero) }) {
            drawPath(tile, Color(AppIcon.TILE_COLOR))
            shifted(-gap()) {
                withTransform({
                    translate(AppIcon.MAGNET_X, AppIcon.MAGNET_Y)
                    rotate(AppIcon.MAGNET_DEGREES, Offset.Zero)
                    scale(AppIcon.MAGNET_SCALE, AppIcon.MAGNET_SCALE, Offset.Zero)
                }) {
                    drawPath(magnet, Color(AppIcon.MAGNET_COLOR))
                    drawPath(tips, Color(AppIcon.TIPS_COLOR))
                }
            }
            shifted(gap()) {
                drawPath(corner, Color(AppIcon.CORNER_COLOR), style = Stroke(AppIcon.CORNER_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** Moves along the diagonal on which the magnet pulls, towards the upper right if [distance] is positive. */
private inline fun DrawScope.shifted(distance: Float, crossinline block: DrawScope.() -> Unit) =
    withTransform({ translate(distance, -distance) }) { block() }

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
