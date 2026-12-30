package magcrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import magcrop.core.AreaFinder
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.EdgeMemory
import magcrop.core.EdgeSnapper
import magcrop.core.ImageSize
import magcrop.core.MagnetRange
import magcrop.core.Point
import magcrop.core.QuadFinder
import magcrop.core.SnapLevel
import magcrop.core.get
import magcrop.core.moved
import magcrop.core.planBatch
import magcrop.core.spanAlong
import magcrop.core.toQuad
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource

/** What happened to an image. Null while it has not been processed. */
sealed interface Outcome {
    /** [needsReview] is set when snapping again found no clear match, so the reference position was kept. */
    class Saved(val result: String, val crop: CropShape, val needsReview: Boolean = false) : Outcome
    class Failed(val reason: StringResource) : Outcome
    data object Skipped : Outcome
}

/** An image the user picked, addressed by [source] in the [ImageStore]. [size] is null if it cannot be opened. */
class BatchItem(val index: Int, val source: String, val size: ImageSize?) {
    var outcome by mutableStateOf<Outcome?>(if (size == null) Outcome.Failed(Res.string.open_failed) else null)

    /** Can still be cropped: neither saved nor failed. */
    val isOpen get() = outcome == null || outcome == Outcome.Skipped
}

/** The crop for one image size and its undo history. Images of the same size share it. */
class CropState(private val size: ImageSize, initial: CropShape? = null) {
    private val full = CropRect(0, 0, size.width, size.height)
    var shape by mutableStateOf(initial ?: full)
        private set

    /** The upright crop, or the latest one if the corners are free. */
    val crop: CropRect get() = shape as? CropRect ?: upright
    private var upright = initial as? CropRect ?: full

    /** The crop with free corners, or null if it is upright. */
    val quad get() = shape as? CropQuad

    /** Whether the crop is being turned with the slider right now. */
    var isTilting by mutableStateOf(false)
        private set

    var selected by mutableStateOf<CropEdge?>(null)
    private val history = mutableStateListOf<CropShape>()
    val canUndo get() = history.isNotEmpty()
    val isChanged get() = shape != full && shape != full.toQuad()

    /** What the reference looks like at the crop edges. Set when leaving the editor. */
    var memory: EdgeMemory? = null

    fun move(edge: CropEdge, position: Int) {
        shape = crop.moved(edge, position, size)
    }

    fun reshape(quad: CropQuad) {
        shape = quad
    }

    /** Frees the corners, or returns to the upright crop from before. */
    fun setFree(free: Boolean) {
        val before = shape
        if (before is CropRect) upright = before
        shape = if (free) crop.toQuad() else upright
        selected = null
        commit(before)
    }

    /** Replaces the whole crop, for example with a saved one. */
    fun apply(next: CropShape) {
        val before = shape
        if (before is CropRect) upright = before
        shape = next
        selected = null
        commit(before)
    }

    fun rotate(degrees: Float) {
        val before = quad ?: return
        shape = before.rotated(degrees, size)
        commit(before)
    }

    /** Turns [from] so that it leans by [tilt] degrees. */
    fun tilt(from: CropQuad, tilt: Float) {
        isTilting = true
        shape = from.rotated(tilt - from.tilt, size)
    }

    /** Takes back a drag that turned out to be something else. */
    fun restore(before: CropShape) {
        shape = before
    }

    /** Call when a drag ends. [before] is the crop from before the drag. */
    fun commit(before: CropShape) {
        isTilting = false
        if (before != shape) history += before
    }

    /** Moves the selected edge to [position]. */
    fun place(position: Int) {
        val edge = selected ?: return
        val before = shape
        move(edge, position)
        commit(before)
    }

    fun undo() {
        shape = history.removeLastOrNull() ?: return
        if (shape is CropQuad) selected = null
    }
}

/** All images picked together and the crop decisions made so far. */
class Session(val items: List<BatchItem>) {
    private val states = HashMap<ImageSize, CropState>()

    /** Whether the edges snap again in every image instead of reusing the exact coordinates. */
    var snapEach by mutableStateOf(false)

    val isBatch get() = items.size > 1
    val openItems get() = items.filter { it.isOpen }
    val savedResults get() = items.mapNotNull { (it.outcome as? Outcome.Saved)?.result }

    fun stateFor(size: ImageSize) = states.getOrPut(size) { CropState(size) }

    /**
     * The crop used for each open image, or null if it will be skipped.
     *
     * Images with the same size as [reference] reuse its coordinates. Other sizes need a crop of their own.
     */
    fun plan(reference: ImageSize): List<Pair<BatchItem, CropShape?>> {
        val crops = states.filter { (size, state) -> size == reference || state.isChanged }.mapValues { it.value.shape }
        val open = openItems
        return open.zip(planBatch(open.map { it.size!! }, crops))
    }
}

/** The image being edited. When [reviewing] a result, the crop applies to this image only. */
class Editor(val session: Session, val item: BatchItem, val image: LoadedImage, val reviewing: Outcome.Saved? = null) {
    val state = if (reviewing != null) CropState(image.size, reviewing.crop) else session.stateFor(image.size)
    val isBatch get() = session.isBatch && reviewing == null

    /** Which part of the image is on screen. */
    val viewport = Viewport(image.size)
    private val areas by lazy { AreaFinder(image.detector) }
    private val quads by lazy { QuadFinder(image.detector) }
    private var lastArea: CropShape? = null

    /**
     * Selects the area around [point]. Doing this again inside it selects the next larger one, and the smallest
     * one again after the largest. Returns false if there is no area.
     */
    suspend fun selectArea(point: Point): Boolean {
        val shape = state.shape
        val current = shape.takeIf { it == lastArea && it.contains(point) }
        val found = withContext(Dispatchers.Default) {
            when (shape) {
                is CropRect -> (current as? CropRect)?.let { areas.find(point, beyond = it) } ?: areas.find(point)
                is CropQuad -> (current as? CropQuad)?.let { quads.find(point, beyond = it) } ?: quads.find(point)
            }
        } ?: return false
        lastArea = found
        state.apply(found)
        return true
    }

    /** Moves the selected edge in [direction], which is 1 or -1: to the next boundary if snapping is strong, or by some [pixels]. */
    fun step(direction: Int, settings: AppSettings, pixels: Int = 1) {
        val edge = state.selected ?: return
        val crop = state.crop
        val target = if (settings.snap == SnapLevel.STRONG) {
            snapper(edge, settings).next(crop[edge], direction, crop.spanAlong(edge), limits(edge)) ?: return
        } else {
            crop[edge] + direction * pixels
        }
        state.place(target)
    }

    fun snapper(edge: CropEdge, settings: AppSettings, start: Int? = null, range: MagnetRange = MagnetRange.Touch): EdgeSnapper {
        val length = if (edge.axis == Axis.VERTICAL) image.size.width else image.size.height
        return EdgeSnapper(image.detector, edge.axis, length, start, edge.keepsAfter, range, settings.lineShare.share)
    }

    /** Where [edge] can be without passing the opposite one. */
    fun limits(edge: CropEdge): IntRange = when (edge) {
        CropEdge.LEFT -> 0 until state.crop.right
        CropEdge.TOP -> 0 until state.crop.bottom
        CropEdge.RIGHT -> state.crop.left + 1..image.size.width
        CropEdge.BOTTOM -> state.crop.top + 1..image.size.height
    }

    private fun CropShape.contains(point: Point) = when (this) {
        is CropRect -> point.x >= left && point.x < right && point.y >= top && point.y < bottom
        is CropQuad -> contains(point)
    }

    /** Call before the image is released, so other images can snap to the same boundaries. */
    fun remember() {
        if (isBatch) state.memory = (state.shape as? CropRect)?.let { EdgeMemory(image.detector, it) }
    }
}
