package magcrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.core.ImageSize
import magcrop.core.get
import magcrop.core.moved
import magcrop.core.planBatch
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource

/** What happened to an image. Null while it has not been processed. */
sealed interface Outcome {
    class Saved(val result: String) : Outcome
    class Failed(val reason: StringResource) : Outcome
    data object Skipped : Outcome
}

/** An image the user picked, addressed by [source] in the [ImageStore]. [size] is null if it cannot be opened. */
class BatchItem(val index: Int, val source: String, val size: ImageSize?) {
    var outcome by mutableStateOf<Outcome?>(if (size == null) Outcome.Failed(Res.string.open_failed) else null)

    /** Can still be cropped: neither saved nor failed. */
    val isOpen get() = outcome == null || outcome == Outcome.Skipped
}

/** The crop rectangle for one image size and its undo history. Images of the same size share it. */
class CropState(private val size: ImageSize) {
    private val full = CropRect(0, 0, size.width, size.height)
    var crop by mutableStateOf(full)
        private set
    var selected by mutableStateOf<CropEdge?>(null)
    private val history = mutableStateListOf<CropRect>()
    val canUndo get() = history.isNotEmpty()
    val isChanged get() = crop != full

    fun move(edge: CropEdge, position: Int) {
        crop = crop.moved(edge, position, size)
    }

    /** Call when a drag ends. [before] is the rectangle from before the drag. */
    fun commit(before: CropRect) {
        if (before != crop) history += before
    }

    fun nudge(delta: Int) {
        val edge = selected ?: return
        val before = crop
        move(edge, crop[edge] + delta)
        commit(before)
    }

    fun undo() {
        crop = history.removeLastOrNull() ?: return
    }
}

/** All images picked together and the crop decisions made so far. */
class Session(val items: List<BatchItem>) {
    private val states = HashMap<ImageSize, CropState>()
    var snapEnabled by mutableStateOf(true)

    val isBatch get() = items.size > 1
    val openItems get() = items.filter { it.isOpen }
    val savedResults get() = items.mapNotNull { (it.outcome as? Outcome.Saved)?.result }

    fun stateFor(size: ImageSize) = states.getOrPut(size) { CropState(size) }

    /**
     * The rectangle used for each open image, or null if it will be skipped.
     *
     * Images with the same size as [reference] reuse its coordinates. Other sizes need a rectangle of their own.
     */
    fun plan(reference: ImageSize): List<Pair<BatchItem, CropRect?>> {
        val crops = states.filter { (size, state) -> size == reference || state.isChanged }.mapValues { it.value.crop }
        val open = openItems
        return open.zip(planBatch(open.map { it.size!! }, crops))
    }
}

/** The image being edited. */
class Editor(val session: Session, val item: BatchItem, val image: LoadedImage) {
    val state = session.stateFor(image.size)
}
