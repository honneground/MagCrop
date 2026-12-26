package magcrop.app

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.max
import kotlin.math.min
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.core.EdgeSnapper
import magcrop.core.ImageSize
import magcrop.core.get
import magcrop.core.spanAlong

private val TouchRadius = 28.dp
private val Margin = 32.dp
private val LoupeSize = 144.dp
private val LoupeCorner = 32.dp

/** Size of one image pixel inside the loupe. */
private val LoupePixel = 6.dp

/** Placement of the image on the canvas: screen = image × [scale] + [offset]. */
private class Viewport(private val image: ImageSize) {
    var scale by mutableFloatStateOf(0f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var fitScale = 1f
    private var area = Size.Zero

    fun fit(size: Size, margin: Float) {
        if (size == area || size.width <= 0f || size.height <= 0f) return
        area = size
        fitScale = max(0.001f, min((size.width - 2 * margin) / image.width, (size.height - 2 * margin) / image.height))
        scale = fitScale
        offset = Offset((size.width - image.width * scale) / 2, (size.height - image.height * scale) / 2)
    }

    fun transform(centroid: Offset, pan: Offset, zoom: Float, maxScale: Float) {
        val next = (scale * zoom).coerceIn(fitScale * 0.8f, max(fitScale, maxScale))
        val anchor = toImage(centroid - pan)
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
    fun toScreen(crop: CropRect) = Rect(
        crop.left * scale + offset.x, crop.top * scale + offset.y,
        crop.right * scale + offset.x, crop.bottom * scale + offset.y,
    )
}

/** [halo] surrounds the frame so it stays visible on any image. */
private class CanvasColors(val frame: Color, val snapped: Color, val halo: Color, val shade: Color)

/** A drag in progress. [touch] is the finger on screen, [snapped] the edges currently held. */
private class ActiveDrag(val edges: List<CropEdge>, val touch: Offset, val snapped: Set<CropEdge>)

@Composable
fun CropCanvas(editor: Editor, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val viewport = remember(editor) { Viewport(editor.image.size) }
    var drag by remember(editor) { mutableStateOf<ActiveDrag?>(null) }
    val description = stringResource(R.string.editor)
    val scheme = MaterialTheme.colorScheme
    val colors = CanvasColors(scheme.primary, scheme.tertiary, scheme.surface, scheme.scrim.copy(alpha = 0.6f))
    // Snapped edges spring to a thicker line.
    val pull by animateFloatAsState(if (drag?.snapped.isNullOrEmpty()) 0f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())

    Canvas(
        modifier
            .clipToBounds()
            .systemGestureExclusion()
            .semantics { contentDescription = description }
            .pointerInput(editor) {
                val radius = TouchRadius.toPx()
                val maxScale = 24.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val edges = edgesNear(viewport.toScreen(editor.state.crop), down.position, radius)
                    val finished = edges.isEmpty() ||
                        dragEdges(editor, viewport, edges, down, density, view) { drag = it }
                    drag = null
                    if (edges.isEmpty() || !finished) {
                        val moved = transform(viewport, maxScale)
                        if (!moved && edges.isEmpty()) editor.state.selected = null
                    }
                }
            }
            .onSizeChanged { viewport.fit(it.toSize(), Margin.value * view.resources.displayMetrics.density) },
    ) {
        if (viewport.scale == 0f) return@Canvas
        drawTiles(editor.image.tiles, viewport.offset, viewport.scale)
        val frame = viewport.toScreen(editor.state.crop)
        drawShade(viewport.imageBounds, frame, colors.shade)
        drawFrame(frame, editor.state.selected, colors)
        drag?.let {
            for (edge in it.snapped) drawEdge(frame, edge, colors.snapped, 2.dp + 4.dp * pull)
            drawLoupe(editor, viewport, it, colors)
        }
    }
}

/** Edges near the finger. Returns two of them near a corner. */
private fun edgesNear(frame: Rect, point: Offset, radius: Float): List<CropEdge> {
    if (!frame.inflate(radius).contains(point)) return emptyList()
    return listOfNotNull(
        nearer(point.x, frame.left, frame.right, radius, CropEdge.LEFT, CropEdge.RIGHT),
        nearer(point.y, frame.top, frame.bottom, radius, CropEdge.TOP, CropEdge.BOTTOM),
    )
}

/** Narrow frames get a smaller inner touch range, so the middle can still pan the image. */
private fun nearer(at: Float, low: Float, high: Float, radius: Float, lowEdge: CropEdge, highEdge: CropEdge): CropEdge? {
    val inside = min(radius, (high - low) / 4)
    return when {
        at <= low + inside -> lowEdge
        at >= high - inside -> highEdge
        else -> null
    }
}

/** Drags crop edges. A second finger cancels the drag and returns false, to zoom instead. */
private suspend fun AwaitPointerEventScope.dragEdges(
    editor: Editor,
    viewport: Viewport,
    edges: List<CropEdge>,
    down: PointerInputChange,
    density: Float,
    view: View,
    onDrag: (ActiveDrag) -> Unit,
): Boolean {
    val before = editor.state.crop
    val size = editor.image.size
    val snappers = edges.associateWith {
        EdgeSnapper(editor.image.detector, it.axis, if (it.axis == Axis.VERTICAL) size.width else size.height, before[it])
    }
    // The distance between finger and edge stays constant, so the edge never jumps under the finger.
    var grab: Offset? = null
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) {
            edges.forEach { editor.state.move(it, before[it]) }
            return false
        }
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null || !change.pressed) {
            editor.state.selected = edges.first()
            editor.state.commit(before)
            return true
        }
        val start = grab ?: change.position.takeIf { (it - down.position).getDistance() > viewConfiguration.touchSlop }?.also { grab = it }
        if (start == null) continue
        editor.state.selected = edges.first()
        val shift = (change.position - start) / viewport.scale
        val snapped = HashSet<CropEdge>()
        for (edge in edges) {
            val raw = before[edge] + if (edge.axis == Axis.VERTICAL) shift.x else shift.y
            val result = snappers.getValue(edge)
                .drag(raw, density / viewport.scale, editor.state.crop.spanAlong(edge), editor.session.snapEnabled)
            editor.state.move(edge, result.position)
            if (result.snapped && editor.state.crop[edge] == result.position) {
                snapped += edge
                if (result.justSnapped) view.tick()
            }
        }
        onDrag(ActiveDrag(edges, change.position, snapped))
        change.consume()
    }
}

/** Pans and zooms until all fingers are lifted. Returns whether anything moved. */
private suspend fun AwaitPointerEventScope.transform(viewport: Viewport, maxScale: Float): Boolean {
    var moved = false
    var event: PointerEvent
    do {
        event = awaitPointerEvent()
        val pan = event.calculatePan()
        val zoom = event.calculateZoom()
        if (pan != Offset.Zero || zoom != 1f) {
            viewport.transform(event.calculateCentroid(), pan, zoom, maxScale)
            moved = true
        }
        event.changes.forEach { if (it.positionChanged()) it.consume() }
    } while (event.changes.any { it.pressed })
    return moved
}

private fun View.tick() {
    performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK,
    )
}

private fun DrawScope.drawTiles(tiles: List<Tile>, offset: Offset, scale: Float) {
    withTransform({
        translate(offset.x, offset.y)
        scale(scale, scale, Offset.Zero)
    }) {
        for (tile in tiles) {
            val size = IntSize(tile.bitmap.width, tile.bitmap.height)
            drawImage(
                tile.bitmap, IntOffset.Zero, size, IntOffset(tile.left, tile.top), size,
                // No smoothing once single pixels are visible.
                filterQuality = if (scale >= 3f) FilterQuality.None else FilterQuality.Medium,
            )
        }
    }
}

private fun DrawScope.drawShade(image: Rect, frame: Rect, color: Color) =
    clipRect(frame.left, frame.top, frame.right, frame.bottom, ClipOp.Difference) { drawRect(color, image.topLeft, image.size) }

private fun DrawScope.drawFrame(frame: Rect, selected: CropEdge?, colors: CanvasColors) {
    for ((color, extra) in listOf(colors.halo to 2.dp, colors.frame to 0.dp)) {
        drawRect(color, frame.topLeft, frame.size, style = Stroke((2.dp + extra).toPx()))
        if (selected != null) drawEdge(frame, selected, color, 4.dp + extra)
        drawHandles(frame, color, (6.dp + extra).toPx())
    }
}

/** Rounded corner brackets, plus a pill in the middle of each edge that is long enough. */
private fun DrawScope.drawHandles(frame: Rect, color: Color, thickness: Float) {
    val length = min(20.dp.toPx(), min(frame.width, frame.height) / 3)
    for ((x, inward) in listOf(frame.left to length, frame.right to -length)) {
        for ((y, down) in listOf(frame.top to length, frame.bottom to -length)) {
            val bracket = Path().apply {
                moveTo(x + inward, y)
                lineTo(x, y)
                lineTo(x, y + down)
            }
            drawPath(bracket, color, style = Stroke(thickness, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    val half = 12.dp.toPx()
    val room = 96.dp.toPx()
    if (frame.width > room) for (y in listOf(frame.top, frame.bottom)) {
        drawLine(color, Offset(frame.center.x - half, y), Offset(frame.center.x + half, y), thickness, StrokeCap.Round)
    }
    if (frame.height > room) for (x in listOf(frame.left, frame.right)) {
        drawLine(color, Offset(x, frame.center.y - half), Offset(x, frame.center.y + half), thickness, StrokeCap.Round)
    }
}

private fun DrawScope.drawEdge(frame: Rect, edge: CropEdge, color: Color, width: Dp) = when (edge) {
    CropEdge.LEFT -> drawLine(color, frame.topLeft, frame.bottomLeft, width.toPx())
    CropEdge.TOP -> drawLine(color, frame.topLeft, frame.topRight, width.toPx())
    CropEdge.RIGHT -> drawLine(color, frame.topRight, frame.bottomRight, width.toPx())
    CropEdge.BOTTOM -> drawLine(color, frame.bottomLeft, frame.bottomRight, width.toPx())
}

/** The loupe shows the pixels at the edge, in the top corner opposite the finger so it stays visible. */
private fun DrawScope.drawLoupe(editor: Editor, viewport: Viewport, drag: ActiveDrag, colors: CanvasColors) {
    val side = LoupeSize.toPx()
    val gap = 12.dp.toPx()
    val left = if (drag.touch.x < size.width / 2) size.width - side - gap else gap
    val box = Rect(Offset(left, gap), Size(side, side))
    val crop = editor.state.crop
    val finger = viewport.toImage(drag.touch)
    val x = drag.edges.firstOrNull { it.axis == Axis.VERTICAL }?.let { crop[it].toFloat() }
    val y = drag.edges.firstOrNull { it.axis == Axis.HORIZONTAL }?.let { crop[it].toFloat() }
    val center = Offset(
        x ?: finger.x.coerceIn(0f, editor.image.size.width.toFloat()),
        y ?: finger.y.coerceIn(0f, editor.image.size.height.toFloat()),
    )
    val scale = max(LoupePixel.toPx(), viewport.scale)
    val corner = CornerRadius(LoupeCorner.toPx())
    clipPath(Path().apply { addRoundRect(RoundRect(box, corner)) }) {
        drawRect(colors.halo, box.topLeft, box.size)
        drawTiles(editor.image.tiles, box.center - center * scale, scale)
        for (edge in drag.edges) {
            val color = if (edge in drag.snapped) colors.snapped else colors.frame
            if (edge.axis == Axis.VERTICAL) {
                drawLine(color, Offset(box.center.x, box.top), Offset(box.center.x, box.bottom), 2.dp.toPx())
            } else {
                drawLine(color, Offset(box.left, box.center.y), Offset(box.right, box.center.y), 2.dp.toPx())
            }
        }
    }
    val outline = if (drag.snapped.isEmpty()) colors.frame else colors.snapped
    drawRoundRect(outline, box.topLeft, box.size, corner, Stroke(4.dp.toPx()))
}
