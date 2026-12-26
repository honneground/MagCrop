package magcrop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.EdgeSnapper
import magcrop.core.ImageSize
import magcrop.core.Point
import magcrop.core.QuadHandle
import magcrop.core.QuadSnapper
import magcrop.core.get
import magcrop.core.spanAlong
import magcrop.core.toQuad
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.stringResource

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
    fun toScreen(point: Point) = Offset(point.x * scale + offset.x, point.y * scale + offset.y)

    /** The corners of the crop on screen, clockwise from the top left. */
    fun toScreen(crop: CropShape): List<Offset> = when (crop) {
        is CropRect -> crop.toQuad()
        is CropQuad -> crop
    }.corners.map(::toScreen)
}

/** [halo] surrounds the frame so it stays visible on any image. */
private class CanvasColors(val frame: Color, val snapped: Color, val halo: Color, val shade: Color)

/** A drag in progress. [touch] is the finger on screen. [sides] are being moved and [snapped] ones are currently held. */
private class ActiveDrag(val sides: Set<Int>, val touch: Offset, val snapped: Set<Int>)

/** Position of the edge among the sides of a [CropQuad]. */
private val CropEdge.side
    get() = when (this) {
        CropEdge.TOP -> 0
        CropEdge.RIGHT -> 1
        CropEdge.BOTTOM -> 2
        CropEdge.LEFT -> 3
    }

@Composable
fun CropCanvas(editor: Editor, modifier: Modifier = Modifier) {
    val tick = rememberTick()
    val margin = with(LocalDensity.current) { Margin.toPx() }
    val viewport = remember(editor) { Viewport(editor.image.size) }
    var drag by remember(editor) { mutableStateOf<ActiveDrag?>(null) }
    val description = stringResource(Res.string.editor)
    val scheme = MaterialTheme.colorScheme
    val colors = CanvasColors(scheme.primary, scheme.tertiary, scheme.surface, scheme.scrim.copy(alpha = 0.6f))
    // Snapped edges spring to a thicker line.
    val pull by animateFloatAsState(if (drag?.snapped.isNullOrEmpty()) 0f else 1f, MaterialTheme.motionScheme.fastSpatialSpec())

    val scope = rememberCoroutineScope()
    var selecting: Job? by remember(editor) { mutableStateOf(null) }

    Canvas(
        modifier
            .clipToBounds()
            .excludeSystemGestures()
            .semantics { contentDescription = description }
            .pointerInput(editor) {
                val radius = TouchRadius.toPx()
                val maxScale = 24.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    selecting?.cancel()
                    val frame = viewport.toScreen(editor.state.shape)
                    val quad = editor.state.quad
                    val grab = if (quad != null) grabQuad(editor, quad, frame, down.position, radius) else grabEdges(editor, frame, down.position, radius)
                    val finished = grab != null && drag(editor, viewport, grab, down, density, tick) { drag = it }
                    drag = null
                    if (!finished) {
                        val moved = transform(viewport, maxScale)
                        if (!moved && grab == null) {
                            editor.state.selected = null
                            val point = viewport.toImage(down.position)
                            if (editor.state.quad == null) selecting = scope.launch { if (editor.selectArea(Point(point.x, point.y))) tick() }
                        }
                    }
                }
            }
            .pointerInput(editor) {
                val maxScale = 24.dp.toPx()
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val change = event.changes.first()
                        viewport.transform(change.position, Offset.Zero, 1.2f.pow(-change.scrollDelta.y), maxScale)
                        change.consume()
                    }
                }
            }
            .onSizeChanged { viewport.fit(it.toSize(), margin) },
    ) {
        if (viewport.scale == 0f) return@Canvas
        drawTiles(editor.image.tiles, viewport.offset, viewport.scale)
        val frame = viewport.toScreen(editor.state.shape)
        drawShade(viewport.imageBounds, frame, colors.shade)
        drawFrame(frame, editor.state.selected?.side, colors)
        drag?.let {
            for (side in it.snapped) drawSide(frame, side, colors.snapped, 2.dp + 4.dp * pull)
            drawLoupe(editor, viewport, it, colors)
        }
    }
}

/** The part of the crop under the finger. [move] applies a distance in image pixels and tells which sides are held. */
private class Grab(val sides: Set<Int>, val move: (shift: Offset, pixelsPerDp: Float) -> Held)
private class Held(val snapped: Set<Int>, val justSnapped: Boolean)

/** Grabs the edges near [point]: two of them near a corner, or null if there are none. */
private fun grabEdges(editor: Editor, corners: List<Offset>, point: Offset, radius: Float): Grab? {
    val frame = Rect(corners[0], corners[2])
    if (!frame.inflate(radius).contains(point)) return null
    val edges = listOfNotNull(
        nearer(point.x, frame.left, frame.right, radius, CropEdge.LEFT, CropEdge.RIGHT),
        nearer(point.y, frame.top, frame.bottom, radius, CropEdge.TOP, CropEdge.BOTTOM),
    ).ifEmpty { return null }
    val state = editor.state
    val before = state.crop
    val size = editor.image.size
    val snappers = edges.associateWith {
        EdgeSnapper(editor.image.detector, it.axis, if (it.axis == Axis.VERTICAL) size.width else size.height, before[it], it.keepsAfter)
    }
    return Grab(edges.mapTo(HashSet()) { it.side }) { shift, pixelsPerDp ->
        state.selected = edges.first()
        val snapped = HashSet<Int>()
        var justSnapped = false
        for (edge in edges) {
            val raw = before[edge] + if (edge.axis == Axis.VERTICAL) shift.x else shift.y
            val result = snappers.getValue(edge).drag(raw, pixelsPerDp, state.crop.spanAlong(edge), editor.session.snapEnabled)
            state.move(edge, result.position)
            if (result.snapped && state.crop[edge] == result.position) {
                snapped += edge.side
                if (result.justSnapped) justSnapped = true
            }
        }
        Held(snapped, justSnapped)
    }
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

/** Grabs the free corner near [point], or else the side near it. */
private fun grabQuad(editor: Editor, quad: CropQuad, corners: List<Offset>, point: Offset, radius: Float): Grab? {
    val corner = corners.indices.minBy { (corners[it] - point).getDistance() }
    val side = corners.indices.minBy { (nearestOnSide(corners, it, point) - point).getDistance() }
    val handle = when {
        (corners[corner] - point).getDistance() <= radius -> QuadHandle.Corner(corner)
        (nearestOnSide(corners, side, point) - point).getDistance() <= radius -> QuadHandle.Side(side)
        else -> return null
    }
    val sides = if (handle is QuadHandle.Corner) setOf(corner, (corner + 3) % 4) else setOf(side)
    val snapper = QuadSnapper(editor.image.detector, handle, quad)
    return Grab(sides) { shift, pixelsPerDp ->
        val result = snapper.drag(Point(shift.x, shift.y), pixelsPerDp, editor.session.snapEnabled)
        editor.state.reshape(result.quad)
        Held(if (result.snapped) sides else emptySet(), result.justSnapped)
    }
}

private fun nearestOnSide(corners: List<Offset>, side: Int, point: Offset): Offset {
    val from = corners[side]
    val along = corners[(side + 1) % 4] - from
    val length = along.getDistanceSquared()
    if (length == 0f) return from
    val offset = point - from
    return from + along * ((offset.x * along.x + offset.y * along.y) / length).coerceIn(0f, 1f)
}

/** Drags part of the crop. A second finger cancels the drag and returns false, to zoom instead. */
private suspend fun AwaitPointerEventScope.drag(
    editor: Editor,
    viewport: Viewport,
    grab: Grab,
    down: PointerInputChange,
    density: Float,
    tick: () -> Unit,
    onDrag: (ActiveDrag) -> Unit,
): Boolean {
    val state = editor.state
    val before = state.shape
    // The distance between finger and edge stays constant, so the edge never jumps under the finger.
    var origin: Offset? = null
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) {
            state.restore(before)
            return false
        }
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null || !change.pressed) {
            if (before is CropRect) state.selected = CropEdge.entries.first { it.side in grab.sides }
            state.commit(before)
            return true
        }
        val start = origin ?: change.position.takeIf { (it - down.position).getDistance() > viewConfiguration.touchSlop }?.also { origin = it }
        if (start == null) continue
        val held = grab.move((change.position - start) / viewport.scale, density / viewport.scale)
        if (held.justSnapped) tick()
        onDrag(ActiveDrag(grab.sides, change.position, held.snapped))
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

private fun outline(corners: List<Offset>) = Path().apply {
    corners.forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
    close()
}

private fun DrawScope.drawShade(image: Rect, corners: List<Offset>, color: Color) =
    clipPath(outline(corners), ClipOp.Difference) { drawRect(color, image.topLeft, image.size) }

private fun DrawScope.drawFrame(corners: List<Offset>, selected: Int?, colors: CanvasColors) {
    for ((color, extra) in listOf(colors.halo to 2.dp, colors.frame to 0.dp)) {
        drawPath(outline(corners), color, style = Stroke((2.dp + extra).toPx()))
        if (selected != null) drawSide(corners, selected, color, 4.dp + extra)
        drawHandles(corners, color, (6.dp + extra).toPx())
    }
}

/** Rounded corner brackets, plus a pill in the middle of each side that is long enough. */
private fun DrawScope.drawHandles(corners: List<Offset>, color: Color, thickness: Float) {
    val sides = corners.indices.map { corners[(it + 1) % 4] - corners[it] }
    val length = min(20.dp.toPx(), sides.minOf { it.getDistance() } / 3)
    for (i in corners.indices) {
        val after = sides[i] / max(1f, sides[i].getDistance())
        val before = sides[(i + 3) % 4].let { it / max(1f, it.getDistance()) }
        val bracket = Path().apply {
            (corners[i] - before * length).let { moveTo(it.x, it.y) }
            lineTo(corners[i].x, corners[i].y)
            (corners[i] + after * length).let { lineTo(it.x, it.y) }
        }
        drawPath(bracket, color, style = Stroke(thickness, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (sides[i].getDistance() > 96.dp.toPx()) {
            val middle = corners[i] + sides[i] / 2f
            val half = after * 12.dp.toPx()
            drawLine(color, middle - half, middle + half, thickness, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawSide(corners: List<Offset>, side: Int, color: Color, width: Dp) =
    drawLine(color, corners[side], corners[(side + 1) % 4], width.toPx())

/** The loupe shows the pixels at the edge, in the top corner opposite the finger so it stays visible. */
private fun DrawScope.drawLoupe(editor: Editor, viewport: Viewport, drag: ActiveDrag, colors: CanvasColors) {
    val side = LoupeSize.toPx()
    val gap = 12.dp.toPx()
    val left = if (drag.touch.x < size.width / 2) size.width - side - gap else gap
    val box = Rect(Offset(left, gap), Size(side, side))
    val frame = viewport.toScreen(editor.state.shape)
    val corner = frame.indices.firstOrNull { it in drag.sides && (it + 3) % 4 in drag.sides }
    val center = viewport.toImage(if (corner != null) frame[corner] else nearestOnSide(frame, drag.sides.first(), drag.touch))
    val scale = max(LoupePixel.toPx(), viewport.scale)
    val rounding = CornerRadius(LoupeCorner.toPx())
    clipPath(Path().apply { addRoundRect(RoundRect(box, rounding)) }) {
        drawRect(colors.halo, box.topLeft, box.size)
        drawTiles(editor.image.tiles, box.center - center * scale, scale)
        val enlarged = frame.map { box.center + (viewport.toImage(it) - center) * scale }
        for (moving in drag.sides) drawSide(enlarged, moving, if (moving in drag.snapped) colors.snapped else colors.frame, 2.dp)
    }
    val rim = if (drag.snapped.isEmpty()) colors.frame else colors.snapped
    drawRoundRect(rim, box.topLeft, box.size, rounding, Stroke(4.dp.toPx()))
}
