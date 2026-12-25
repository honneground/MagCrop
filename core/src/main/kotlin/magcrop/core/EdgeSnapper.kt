package magcrop.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** Result of a drag step. [justSnapped] is true only at the moment of snapping, to trigger haptics. */
public data class DragResult(val position: Int, val snapped: Boolean, val justSnapped: Boolean)

/**
 * The feel of dragging one crop edge: it snaps near a boundary and lets go only further away.
 *
 * Create a new one for each drag. Distances are in dp, so zooming in makes snapping finer.
 */
public class EdgeSnapper(
    private val detector: EdgeDetector,
    private val axis: Axis,
    private val length: Int,
    private val enterDp: Float = 12f,
    private val exitDp: Float = 18f,
) {
    init {
        require(exitDp >= enterDp) { "The exit distance cannot be smaller than the enter distance" }
    }

    private var held: Int? = null

    /**
     * [raw] is the image coordinate under the finger, [pixelsPerDp] the image pixels per dp at the current zoom,
     * and [span] the range the rectangle covers in the other direction. Does not snap unless [enabled].
     */
    public fun drag(raw: Float, pixelsPerDp: Float, span: IntRange, enabled: Boolean = true): DragResult {
        val free = raw.roundToInt().coerceIn(0, length)
        if (!enabled) {
            held = null
            return DragResult(free, snapped = false, justSnapped = false)
        }
        val previous = held
        val found = detector.snap(axis, raw, enterDp * pixelsPerDp, span)?.position
        val next = if (previous != null && abs(raw - previous) <= exitDp * pixelsPerDp) {
            // Once held, another boundary must be clearly closer to take over, so the edge does not flicker between two.
            val margin = (exitDp - enterDp) * pixelsPerDp
            if (found != null && abs(raw - found) + margin < abs(raw - previous)) found else previous
        } else {
            found
        }
        held = next
        return DragResult(next ?: free, snapped = next != null, justSnapped = next != null && next != previous)
    }
}
