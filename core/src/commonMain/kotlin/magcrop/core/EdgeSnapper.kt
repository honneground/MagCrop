package magcrop.core

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Result of a drag step. [justSnapped] is true only at the moment of snapping, to trigger haptics. */
public data class DragResult(val position: Int, val snapped: Boolean, val justSnapped: Boolean)

/**
 * The feel of dragging one crop edge: it snaps near a boundary and lets go only further away.
 *
 * Create a new one for each drag. [start] is the edge's original position, which does not hold it until it has left.
 * [keepsAfter] is true for left and top edges and false for the others, so that half-covered pixels stay outside the crop.
 * Distances are in dp, so zooming in makes snapping finer. They apply to strong boundaries and shrink for weak ones.
 */
public class EdgeSnapper(
    private val detector: EdgeDetector,
    private val axis: Axis,
    private val length: Int,
    private val start: Int? = null,
    private val keepsAfter: Boolean? = null,
    private val enterDp: Float = 12f,
    private val exitDp: Float = 18f,
) {
    init {
        require(exitDp >= enterDp) { "The exit distance cannot be smaller than the enter distance" }
    }

    private var held: SnapTarget? = null
    private var departed = start == null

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
        if (start != null && abs(raw - start) > enterDp * pixelsPerDp) departed = true
        val found = detector.snap(axis, raw, enterDp * pixelsPerDp, span) { !departed && final(it, span) == start }
        val next = if (previous != null && abs(raw - previous.position) <= exitDp * pixelsPerDp * previous.pull) {
            // Another boundary takes over once it is slightly closer. The margin stops flicker from a trembling
            // finger, and shrinks with the gap so that every one of several close boundaries can be reached.
            val margin = if (found == null) 0f else min(pixelsPerDp, abs(found.position - previous.position) * SWITCH_SHARE)
            if (found != null && abs(raw - found.position) + margin < abs(raw - previous.position)) found else previous
        } else {
            found
        }
        held = next
        return DragResult(next?.let { final(it.position, span) } ?: free, next != null, next != null && next.position != previous?.position)
    }

    private fun final(position: Int, span: IntRange) =
        if (keepsAfter == null) position else detector.withoutBlend(axis, position, span, keepsAfter)

    private companion object {
        const val SWITCH_SHARE = 0.125f
    }
}
