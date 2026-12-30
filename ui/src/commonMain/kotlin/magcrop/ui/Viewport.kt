package magcrop.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max
import kotlin.math.min
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.ImageSize
import magcrop.core.Point
import magcrop.core.toQuad

/** This much of the image stays visible around the crop, as a share of its size, to drag the edges outwards again. */
private const val SURROUNDINGS = 0.1f

/** The view stays as it is while the crop would grow by less than this factor on screen. */
private const val NOTICEABLE = 1.15f

/**
 * Placement of the image on the canvas: screen = image × [scale] + [offset].
 *
 * It follows the crop until the user moves or zooms the image, and again once the whole image is back in view.
 */
class Viewport(private val image: ImageSize) {
    var scale by mutableFloatStateOf(0f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private val whole = Rect(0f, 0f, image.width.toFloat(), image.height.toFloat())
    private var content = whole
    private var area = Size.Zero
    private var margin = 0f
    private var closest = Float.MAX_VALUE
    private var isManual = false
    private var latest: CropShape? = null
    private var isSettled = true

    /** Shows everything that matters in a canvas of this [size]. A pixel of the image gets no larger than [closest] on its own. */
    fun fit(size: Size, margin: Float, closest: Float) {
        if (size == area || size.width <= 0f || size.height <= 0f) return
        area = size
        this.margin = margin
        this.closest = closest
        isManual = false
        // A movement on its way takes the new size into account.
        if (!isSettled) return
        scale = scaleFor(content)
        offset = offsetFor(content, scale)
    }

    private fun scaleFor(content: Rect): Float {
        fun fitting(content: Rect) = max(0.001f, min((area.width - 2 * margin) / content.width, (area.height - 2 * margin) / content.height))
        return min(fitting(content), max(fitting(whole), closest))
    }

    private fun offsetFor(content: Rect, scale: Float) = Offset(area.width / 2, area.height / 2) - content.center * scale

    /** Moves to the [crop], unless the user has chosen another view that still shows some of it. Small changes do not move anything. */
    suspend fun follow(crop: CropShape, spec: AnimationSpec<Float>) {
        val corners = crop.quad.corners
        val bounds = Rect(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
        val spare = max(bounds.width, bounds.height) * SURROUNDINGS
        val room = Rect(min(0f, bounds.left), min(0f, bounds.top), max(whole.right, bounds.right), max(whole.bottom, bounds.bottom))
        val next = bounds.inflate(spare).intersect(room)
        val onScreen = Rect(bounds.topLeft * scale + offset, bounds.size * scale)
        val canvas = Rect(Offset.Zero, area)
        // The same crop again: go on if a touch stopped the movement, but leave a view that the user has chosen.
        if (crop == latest && isSettled) return
        latest = crop
        isSettled = true
        content = next
        if (area == Size.Zero || isManual && onScreen.overlaps(canvas)) return
        val toScale = scaleFor(next)
        val fits = canvas.deflate(margin / 2).let { onScreen.left >= it.left && onScreen.top >= it.top && onScreen.right <= it.right && onScreen.bottom <= it.bottom }
        // The whole image is always shown exactly, so that undoing everything leads back to the first view.
        if (next != whole && fits && toScale / scale in 1 / NOTICEABLE..NOTICEABLE) return
        isManual = false
        isSettled = false
        val fromScale = scale
        val fromOffset = offset
        animate(0f, 1f, animationSpec = spec) { share, _ ->
            if (isSettled) return@animate // The user has taken over.
            // The canvas may change its size in the meantime.
            val target = scaleFor(next)
            scale = fromScale + (target - fromScale) * share
            offset = fromOffset + (offsetFor(next, target) - fromOffset) * share
        }
        isSettled = true
    }

    fun transform(centroid: Offset, pan: Offset, zoom: Float, maxScale: Float) {
        val smallest = scaleFor(whole)
        val next = (scale * zoom).coerceIn(min(scale, smallest * 0.8f), max(scale, max(smallest, maxScale)))
        val anchor = toImage(centroid - pan)
        isManual = next > smallest
        isSettled = true
        scale = next
        val moved = centroid - anchor * next
        // Keep the image centre inside the canvas so it cannot get lost.
        val halfWidth = image.width * next / 2
        val halfHeight = image.height * next / 2
        offset = Offset(
            moved.x.coerceIn(min(-halfWidth, area.width / 2 - 2 * halfWidth), max(area.width - halfWidth, area.width / 2)),
            moved.y.coerceIn(min(-halfHeight, area.height / 2 - 2 * halfHeight), max(area.height - halfHeight, area.height / 2)),
        )
    }

    val imageBounds get() = Rect(offset, Size(image.width * scale, image.height * scale))
    fun toImage(point: Offset) = (point - offset) / scale
    fun toScreen(point: Point) = Offset(point.x * scale + offset.x, point.y * scale + offset.y)

    /** The corners of the crop on screen, clockwise from the top left. */
    fun toScreen(crop: CropShape): List<Offset> = crop.quad.corners.map(::toScreen)
}

internal val CropShape.quad
    get() = when (this) {
        is CropRect -> toQuad()
        is CropQuad -> this
    }
