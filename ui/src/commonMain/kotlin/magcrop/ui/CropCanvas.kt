package magcrop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.ImageSize
import magcrop.core.LineGuide
import magcrop.core.MagnetRange
import magcrop.core.Point
import magcrop.core.QuadHandle
import magcrop.core.QuadSnapper
import magcrop.core.SnapLevel
import magcrop.core.get
import magcrop.core.spanAlong
import magcrop.core.toQuad
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val TouchRadius = 24.dp
private val Margin = 32.dp

/** The loupe takes this share of the shorter side of the canvas, so it grows with the window. */
private const val LOUPE_SHARE = 0.29f
private val SmallestLoupe = 112.dp
private val LargestLoupe = 320.dp
private val LoupeCorner = 28.dp

/** The loupe enlarges this many times, so its surroundings stay recognisable. */
private const val LOUPE_ZOOM = 3f

private val LineWidth = 1.dp
private val SelectedWidth = 1.5.dp
private val HandleWidth = 3.dp
private val HaloWidth = 0.5.dp

/** The rim of the loupe grows by this much at the moment an edge snaps. The edge itself never does, or it would hide what it snapped to. */
private val RimWidth = 2.dp
private val PulseWidth = 2.dp

/** This share of the loupe around its centre stays free of lines, so that the boundary itself can be seen. */
private const val LOUPE_OPENING = 0.4f

/** Magnets are shown up to this distance from the moving edge. */
private val GuideRange = 32.dp

private const val SLANTED_GUIDE_ALPHA = 0.6f

/** Other magnets stay in the background while an edge is held, and are not shown this close to it. */
private const val HELD_GUIDE_ALPHA = 0.5f
private val HeldGuideGap = 6.dp

/** Size of one image pixel inside the loupe. */
private val LoupePixel = 6.dp

/** Placement of the image on the canvas: screen = image × [scale] + [offset]. */
private class Viewport(private val image: ImageSize) {
    var scale by mutableFloatStateOf(0f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private val whole = Rect(0f, 0f, image.width.toFloat(), image.height.toFloat())
    private var content = whole
    private var fitScale = 1f
    private var fitOffset = Offset.Zero
    private var area = Size.Zero
    private var margin = 0f

    fun fit(size: Size, margin: Float) {
        if (size == area || size.width <= 0f || size.height <= 0f) return
        area = size
        this.margin = margin
        fit()
        scale = fitScale
        offset = fitOffset
    }

    private fun fit() {
        fitScale = max(0.001f, min((area.width - 2 * margin) / content.width, (area.height - 2 * margin) / content.height))
        fitOffset = Offset(area.width / 2, area.height / 2) - content.center * fitScale
    }

    /** Makes room for a crop that reaches beyond the image, unless the user has moved or zoomed the image. */
    suspend fun makeRoom(crop: CropShape, spec: AnimationSpec<Float>) {
        val corners = (crop as? CropQuad)?.corners.orEmpty()
        val next = corners.fold(whole) { it, corner -> Rect(min(it.left, corner.x), min(it.top, corner.y), max(it.right, corner.x), max(it.bottom, corner.y)) }
        if (next == content) return
        content = next
        if (area == Size.Zero) return
        val untouched = scale == fitScale && offset == fitOffset
        fit()
        if (!untouched) return
        val fromScale = scale
        val fromOffset = offset
        try {
            animate(0f, 1f, animationSpec = spec) { share, _ ->
                scale = fromScale + (fitScale - fromScale) * share
                offset = fromOffset + (fitOffset - fromOffset) * share
            }
        } finally {
            // Also when the crop changes again meanwhile, so the image still counts as untouched.
            scale = fitScale
            offset = fitOffset
        }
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

/** A drag in progress. [touch] is the finger on screen. [sides] are being moved and [snapped] ones are currently held. [boundary] is where the latest one can be seen, in image coordinates. */
private class ActiveDrag(val sides: Set<Int>, val touch: Offset, val snapped: Set<Int>, val guides: List<Guide>, val boundary: Offset?)

/** Position of the edge among the sides of a [CropQuad]. */
private val CropEdge.side
    get() = when (this) {
        CropEdge.TOP -> 0
        CropEdge.RIGHT -> 1
        CropEdge.BOTTOM -> 2
        CropEdge.LEFT -> 3
    }

@Composable
fun CropCanvas(editor: Editor, settings: AppSettings, modifier: Modifier = Modifier) {
    val tick = rememberTick()
    val margin = with(LocalDensity.current) { Margin.toPx() }
    val viewport = remember(editor) { Viewport(editor.image.size) }
    var drag by remember(editor) { mutableStateOf<ActiveDrag?>(null) }
    val description = stringResource(Res.string.editor)
    val scheme = MaterialTheme.colorScheme
    // The frame lies on darkened content, so it needs the light tones in both themes.
    val isDark = scheme.surface.luminance() < 0.5f
    val colors = CanvasColors(
        frame = if (isDark) scheme.primary else scheme.inversePrimary,
        snapped = scheme.tertiaryFixedDim,
        halo = scheme.scrim.copy(alpha = 0.7f),
        shade = scheme.scrim.copy(alpha = 0.6f),
    )
    // The loupe flashes at the moment an edge snaps.
    val pulse = remember(editor) { Animatable(0f) }
    val fade = MaterialTheme.motionScheme.slowEffectsSpec<Float>()

    // Strongly snapping edges jump between boundaries. A short glide shows where they went.
    val glide: AnimationSpec<Float> = if (drag != null && settings.snap == SnapLevel.STRONG) MaterialTheme.motionScheme.fastEffectsSpec() else snap()
    val crop = editor.state.crop
    val shown = listOf(crop.left, crop.top, crop.right, crop.bottom).map { animateFloatAsState(it.toFloat(), glide) }

    // Perspective needs slanted lines. Looking for them takes a moment, so start before the first drag.
    val isFree = editor.state.quad != null
    LaunchedEffect(editor, isFree) { if (isFree) withContext(Dispatchers.Default) { editor.image.detector.prepareLines() } }

    val shape = editor.state.shape
    val move = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    // Not during a drag, or the image would move under the finger.
    LaunchedEffect(viewport, shape, drag == null) { if (drag == null) viewport.makeRoom(shape, move) }

    val scope = rememberCoroutineScope()
    var selecting: Job? by remember(editor) { mutableStateOf(null) }

    Canvas(
        modifier
            .clipToBounds()
            .excludeSystemGestures()
            .semantics { contentDescription = description }
            .pointerInput(editor, settings) {
                val radius = TouchRadius.toPx()
                val maxScale = 24.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    selecting?.cancel()
                    val frame = viewport.toScreen(editor.state.shape)
                    val quad = editor.state.quad
                    val range = if (down.type == PointerType.Mouse) MagnetRange.Mouse else MagnetRange.Touch
                    val grab = if (quad != null) grabQuad(editor, settings, quad, viewport, down.position, radius, range) else grabEdges(editor, settings, frame, down.position, radius, range)
                    val finished = grab != null && drag(editor, viewport, grab, down, density, {
                        tick()
                        scope.launch {
                            pulse.snapTo(1f)
                            pulse.animateTo(0f, fade)
                        }
                    }) { drag = it }
                    drag = null
                    if (!finished) {
                        val moved = transform(viewport, maxScale)
                        if (!moved && grab == null) {
                            editor.state.selected = null
                            val point = viewport.toImage(down.position)
                            selecting = scope.launch { if (editor.selectArea(Point(point.x, point.y))) tick() }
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
        val frame = editor.state.quad?.let(viewport::toScreen) ?: shown.map { it.value }.let { (left, top, right, bottom) ->
            listOf(Point(left, top), Point(right, top), Point(right, bottom), Point(left, bottom)).map(viewport::toScreen)
        }
        editor.state.quad?.let { quad -> clipPath(outline(frame)) { drawBeyond(editor.image, quad, viewport.offset, viewport.scale) } }
        drawTiles(editor.image.tiles, viewport.offset, viewport.scale)
        drawShade(viewport.imageBounds, frame, colors.shade)
        drag?.let { drawGuides(it.guides, viewport, colors) }
        drawFrame(frame, editor.state.selected?.side, drag, settings.corners, colors)
        drag?.let { drawLoupe(editor, viewport, it, settings, pulse.value, colors) }
    }
}

/** The part of the crop under the finger. [move] applies a distance in image pixels and tells which sides are held. */
private class Grab(val sides: Set<Int>, val move: (shift: Offset, pixelsPerDp: Float) -> Held)
private class Held(val snapped: Set<Int>, val justSnapped: Boolean, val guides: List<Guide> = emptyList(), val boundary: Offset? = null)

/** A boundary near a moving edge, in image coordinates. */
private class Guide(val from: Point, val to: Point, val alpha: Float)

/** Grabs the edge near [point], or both edges near a corner if corners can be dragged. Returns null if there are none. */
private fun grabEdges(editor: Editor, settings: AppSettings, corners: List<Offset>, point: Offset, radius: Float, range: MagnetRange): Grab? {
    val frame = Rect(corners[0], corners[2])
    if (!frame.inflate(radius).contains(point)) return null
    val near = listOfNotNull(
        nearer(point.x, frame.left, frame.right, radius, CropEdge.LEFT, CropEdge.RIGHT),
        nearer(point.y, frame.top, frame.bottom, radius, CropEdge.TOP, CropEdge.BOTTOM),
    ).ifEmpty { return null }
    val edges = if (settings.corners) near else listOf(
        near.minBy {
            when (it) {
                CropEdge.LEFT -> abs(point.x - frame.left)
                CropEdge.TOP -> abs(point.y - frame.top)
                CropEdge.RIGHT -> abs(point.x - frame.right)
                CropEdge.BOTTOM -> abs(point.y - frame.bottom)
            }
        },
    )
    val state = editor.state
    val before = state.crop
    val snappers = edges.associateWith { editor.snapper(it, settings, before[it], range) }
    // Stays the same between two boundaries, so that the loupe does not jump back and forth.
    val single = edges.singleOrNull()?.takeIf { settings.loupe == LoupeMode.BOUNDARY }
    fun seen(edge: CropEdge) = snappers.getValue(edge).visibleAt(state.crop[edge], state.crop.spanAlong(edge))
    var along = single?.let(::seen)
    return Grab(edges.mapTo(HashSet()) { it.side }) { shift, pixelsPerDp ->
        state.selected = edges.first()
        val snapped = HashSet<Int>()
        var justSnapped = false
        val guides = ArrayList<Guide>()
        for (edge in edges) {
            val raw = before[edge] + if (edge.axis == Axis.VERTICAL) shift.x else shift.y
            val result = snappers.getValue(edge).drag(raw, pixelsPerDp, state.crop.spanAlong(edge), settings.snap, editor.limits(edge))
            state.move(edge, result.position)
            if (result.snapped && state.crop[edge] == result.position) {
                snapped += edge.side
                if (result.justSnapped) justSnapped = true
            }
            if (settings.snap != SnapLevel.OFF) {
                val span = state.crop.spanAlong(edge)
                val isHeld = edge.side in snapped
                for (magnet in snappers.getValue(edge).magnets(result.position.toFloat(), pixelsPerDp, span, GuideRange.value, settings.snap)) {
                    if (isHeld && abs(magnet.position - result.position) < HeldGuideGap.value * pixelsPerDp) continue
                    val near = 1 - abs(magnet.position - result.position) / (GuideRange.value * pixelsPerDp)
                    val at = magnet.position.toFloat()
                    val from = if (edge.axis == Axis.VERTICAL) Point(at, span.first.toFloat()) else Point(span.first.toFloat(), at)
                    val to = if (edge.axis == Axis.VERTICAL) Point(at, span.last + 1f) else Point(span.last + 1f, at)
                    guides += Guide(from, to, near.coerceIn(0f, 1f) * (0.5f + magnet.strength / 2).coerceAtMost(1f) * if (isHeld) HELD_GUIDE_ALPHA else 1f)
                }
            }
        }
        if (single != null && snapped.isNotEmpty()) seen(single)?.let { along = it }
        val boundary = along?.let {
            val at = state.crop[single!!].toFloat()
            if (single.axis == Axis.VERTICAL) Offset(at, it + 0.5f) else Offset(it + 0.5f, at)
        }
        Held(snapped, justSnapped, guides, boundary)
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

/** Grabs the free corner near [point] if corners can be dragged, or else the side near it. */
private fun grabQuad(editor: Editor, settings: AppSettings, quad: CropQuad, viewport: Viewport, point: Offset, radius: Float, range: MagnetRange): Grab? {
    val corners = viewport.toScreen(quad)
    val corner = corners.indices.minBy { (corners[it] - point).getDistance() }
    val side = corners.indices.minBy { (nearestOnSide(corners, it, point) - point).getDistance() }
    val handle = when {
        settings.corners && (corners[corner] - point).getDistance() <= radius -> QuadHandle.Corner(corner)
        (nearestOnSide(corners, side, point) - point).getDistance() <= radius -> QuadHandle.Side(side)
        else -> return null
    }
    val sides = if (handle is QuadHandle.Corner) setOf(corner, (corner + 3) % 4) else setOf(side)
    val grabbed = (handle as? QuadHandle.Side)?.let { viewport.toImage(nearestOnSide(corners, it.index, point)) }?.let { Point(it.x, it.y) }
    val snapper = QuadSnapper(editor.image.detector, handle, quad, range, grabbed)
    return Grab(sides) { offset, pixelsPerDp ->
        val shift = Point(offset.x, offset.y)
        val result = snapper.drag(shift, pixelsPerDp, settings.snap)
        editor.state.reshape(result.quad)
        val near = if (settings.snap == SnapLevel.STRONG) snapper.guides(shift, GuideRange.value * pixelsPerDp) else emptyList()
        val held = if (result.snapped) sides else emptySet()
        // The line that holds a side must stay visible itself.
        val others = near.filter { guide -> held.none { result.quad.sideCovers(it, guide, HeldGuideGap.value * pixelsPerDp) } }
        Held(held, result.justSnapped, others.map { Guide(it.from, it.to, if (held.isEmpty()) SLANTED_GUIDE_ALPHA else HELD_GUIDE_ALPHA) })
    }
}

/** Whether [guide] runs along [side], nowhere further than [within] pixels from its line. */
private fun CropQuad.sideCovers(side: Int, guide: LineGuide, within: Float): Boolean {
    val from = corners[side]
    val along = corners[(side + 1) % 4] - from
    val length = along.distanceTo(Point(0f, 0f))
    return listOf(guide.from, guide.to).all { abs(along.x * (it.y - from.y) - along.y * (it.x - from.x)) <= within * length }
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
        onDrag(ActiveDrag(grab.sides, change.position, held.snapped, held.guides, held.boundary))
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

/** Shows how the result continues where [crop] reaches beyond the image: with the pixels at the image border. Draw the image on top. */
private fun DrawScope.drawBeyond(image: LoadedImage, crop: CropQuad, offset: Offset, scale: Float) {
    fun outside(distance: Float) = max(0, ceil(distance).toInt())
    val left = outside(-crop.corners.minOf { it.x })
    val top = outside(-crop.corners.minOf { it.y })
    val right = outside(crop.corners.maxOf { it.x } - image.size.width)
    val bottom = outside(crop.corners.maxOf { it.y } - image.size.height)
    if (max(left, right) + max(top, bottom) == 0) return
    /** Parts of a tile in one direction: itself, and its first or last pixel stretched if it lies at the image border. */
    class Part(val from: Int, val length: Int, val to: Int, val stretched: Int)
    // These parts lead a little under the image, or a fine gap could show between them.
    val overlap = ceil(2 / scale).toInt()
    fun parts(at: Int, length: Int, whole: Int, before: Int, after: Int) = listOfNotNull(
        Part(0, length, at, length),
        Part(0, 1, -before, before + overlap).takeIf { at == 0 && before > 0 },
        Part(length - 1, 1, whole - overlap, after + overlap).takeIf { at + length == whole && after > 0 },
    )
    withTransform({
        translate(offset.x, offset.y)
        scale(scale, scale, Offset.Zero)
    }) {
        for (tile in image.tiles) {
            val columns = parts(tile.left, tile.bitmap.width, image.size.width, left, right)
            val rows = parts(tile.top, tile.bitmap.height, image.size.height, top, bottom)
            for (x in columns) for (y in rows) if (x != columns[0] || y != rows[0]) drawImage(
                tile.bitmap, IntOffset(x.from, y.from), IntSize(x.length, y.length), IntOffset(x.to, y.to), IntSize(x.stretched, y.stretched),
                filterQuality = FilterQuality.None,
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

/**
 * Draws the frame and its handles only outside the crop. So the crop ends exactly at the inner side of the line,
 * and nothing that is kept gets covered. Lines are drawn twice as wide, because their inner half is cut off.
 *
 * Sides that move are as thin as possible, to show what they are next to. Being held only changes their color.
 */
private fun DrawScope.drawFrame(corners: List<Offset>, selected: Int?, drag: ActiveDrag?, showCorners: Boolean, colors: CanvasColors) =
    clipPath(outline(corners), ClipOp.Difference) {
        for ((color, extra) in listOf(colors.halo to HaloWidth, colors.frame to 0.dp)) {
            drawPath(outline(corners), color, style = Stroke(((LineWidth + extra) * 2).toPx()))
            drawHandles(corners, color, ((HandleWidth + extra) * 2).toPx(), showCorners, drag?.sides.orEmpty())
            if (selected != null && drag == null) drawSide(corners, selected, color, (SelectedWidth + extra) * 2)
        }
        for (side in drag?.snapped.orEmpty()) drawSide(corners, side, colors.snapped, LineWidth * 2)
    }

/** A short bar in the middle of each side that is long enough, plus corner brackets if corners can be dragged. Sides that are [moving] have none. */
private fun DrawScope.drawHandles(corners: List<Offset>, color: Color, thickness: Float, showCorners: Boolean, moving: Set<Int>) {
    val sides = corners.indices.map { corners[(it + 1) % 4] - corners[it] }
    val length = min(16.dp.toPx(), sides.minOf { it.getDistance() } / 3)
    for (i in corners.indices) {
        val after = sides[i] / max(1f, sides[i].getDistance())
        val before = sides[(i + 3) % 4].let { it / max(1f, it.getDistance()) }
        val bracket = Path().apply {
            (corners[i] - before * length).let { moveTo(it.x, it.y) }
            lineTo(corners[i].x, corners[i].y)
            (corners[i] + after * length).let { lineTo(it.x, it.y) }
        }
        if (showCorners && i !in moving && (i + 3) % 4 !in moving) drawPath(bracket, color, style = Stroke(thickness, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (i !in moving && sides[i].getDistance() > (if (showCorners) 96.dp else 48.dp).toPx()) {
            val middle = corners[i] + sides[i] / 2f
            val half = after * (if (showCorners) 10.dp else 16.dp).toPx()
            drawLine(color, middle - half, middle + half, thickness, StrokeCap.Round)
        }
    }
}

/** Shows where the moving edges can snap to. Magnets get clearer as the edge comes closer. Only the edge itself takes the color for being held. */
private fun DrawScope.drawGuides(guides: List<Guide>, viewport: Viewport, colors: CanvasColors) {
    for (guide in guides) {
        val from = viewport.toScreen(guide.from)
        val to = viewport.toScreen(guide.to)
        // A dark rim keeps the light line visible on light content.
        drawLine(colors.halo.copy(alpha = colors.halo.alpha * guide.alpha), from, to, (LineWidth + HaloWidth * 2).toPx())
        drawLine(colors.frame.copy(alpha = guide.alpha), from, to, LineWidth.toPx())
    }
}

private fun DrawScope.drawSide(corners: List<Offset>, side: Int, color: Color, width: Dp) =
    drawLine(color, corners[side], corners[(side + 1) % 4], width.toPx())

/**
 * The loupe is in the top corner opposite the finger, so it stays visible.
 *
 * It shows the corner that moves, or else the part of the edge that the user has chosen.
 */
private fun DrawScope.drawLoupe(editor: Editor, viewport: Viewport, drag: ActiveDrag, settings: AppSettings, pulse: Float, colors: CanvasColors) {
    val length = (size.minDimension * LOUPE_SHARE).coerceIn(SmallestLoupe.toPx(), LargestLoupe.toPx()) * settings.loupeSize.factor
    val gap = 12.dp.toPx()
    val left = if (drag.touch.x < size.width / 2) size.width - length - gap else gap
    val box = Rect(Offset(left, gap), Size(length, length))
    val frame = viewport.toScreen(editor.state.shape)
    val corner = frame.indices.firstOrNull { it in drag.sides && (it + 3) % 4 in drag.sides }
    val moving = drag.sides.first()
    val center = drag.boundary ?: viewport.toImage(
        when {
            corner != null -> frame[corner]
            settings.loupe == LoupeMode.FINGER -> nearestOnSide(frame, moving, drag.touch)
            else -> (frame[moving] + frame[(moving + 1) % 4]) / 2f
        },
    )
    val scale = max(viewport.scale, min(viewport.scale * LOUPE_ZOOM, LoupePixel.toPx()))
    val rounding = CornerRadius(LoupeCorner.toPx())
    clipPath(Path().apply { addRoundRect(RoundRect(box, rounding)) }) {
        drawRect(colors.halo, box.topLeft, box.size)
        val enlarged = frame.map { box.center + (viewport.toImage(it) - center) * scale }
        editor.state.quad?.let { quad -> clipPath(outline(enlarged)) { drawBeyond(editor.image, quad, box.center - center * scale, scale) } }
        drawTiles(editor.image.tiles, box.center - center * scale, scale)
        // Like the frame, the line lies outside the crop. It leaves the middle open.
        val opening = Rect(box.center, length * LOUPE_OPENING / 2)
        clipRect(opening.left, opening.top, opening.right, opening.bottom, ClipOp.Difference) {
            clipPath(outline(enlarged), ClipOp.Difference) {
                for (side in drag.sides) drawSide(enlarged, side, if (side in drag.snapped) colors.snapped else colors.frame, LineWidth * 2)
            }
        }
    }
    val rim = if (drag.snapped.isEmpty()) colors.frame else colors.snapped
    drawRoundRect(rim, box.topLeft, box.size, rounding, Stroke((RimWidth + PulseWidth * pulse).toPx()))
}
