package magcrop.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** Result of a drag step. [justSnapped] is true only at the moment of snapping, to trigger haptics. */
public data class DragResult(val position: Int, val snapped: Boolean, val justSnapped: Boolean)

/** A boundary that attracts edges. [strength] is up to 1 for a clear line along the whole crop. */
public data class Magnet(val position: Int, val strength: Float)

/**
 * How far magnets act, in dp on screen, so zooming in makes them finer.
 *
 * Within [hold], an edge rests on the magnet. Up to [reach], it gets there faster than the finger.
 */
public data class MagnetRange(val hold: Float, val reach: Float) {
    init {
        require(0 < hold && hold < reach) { "The reach must be larger than the hold" }
    }

    public companion object {
        public val Touch: MagnetRange = MagnetRange(hold = 4f, reach = 9f)

        /** A mouse is more precise than a finger and does not hide what is below it. */
        public val Mouse: MagnetRange = MagnetRange(hold = 3f, reach = 7f)
    }
}

/**
 * Turns the distance between finger and magnet into the distance between edge and magnet.
 *
 * Zero up to [hold], unchanged from [reach] on, and without a jump in between. So the edge speeds up towards the
 * magnet, rests, and catches up with the finger afterwards, and every position in between can still be reached.
 */
internal fun attract(distance: Float, hold: Float, reach: Float): Float = when {
    distance <= hold -> 0f
    distance >= reach -> distance
    else -> (distance - hold) * reach / (reach - hold)
}

/**
 * The feel of dragging one crop edge. It follows the finger, except close to clear boundaries, which attract it.
 *
 * Create a new one for each drag. [start] is the edge's original position, which does not hold it until it has left.
 * [keepsAfter] is true for left and top edges and false for the others, so that half-covered pixels stay outside the crop.
 */
public class EdgeSnapper(
    private val detector: EdgeDetector,
    private val axis: Axis,
    private val length: Int,
    private val start: Int? = null,
    private val keepsAfter: Boolean? = null,
    private val range: MagnetRange = MagnetRange.Touch,
) {
    private var held: Int? = null
    private var departed = start == null
    private var correction: Float? = null

    /**
     * [raw] is the image coordinate under the finger, [pixelsPerDp] the image pixels per dp at the current zoom,
     * and [span] the range the rectangle covers in the other direction. Does not snap unless [enabled].
     */
    public fun drag(raw: Float, pixelsPerDp: Float, span: IntRange, enabled: Boolean = true): DragResult {
        if (!enabled) {
            held = null
            return DragResult(raw.roundToInt().coerceIn(0, length), snapped = false, justSnapped = false)
        }
        // An edge that was left close to a magnet is where a finger further away would have put it.
        val offset = correction ?: startCorrection(pixelsPerDp, span).also { correction = it }
        val finger = raw + offset
        if (start != null && abs(finger - start) > range.reach * pixelsPerDp) departed = true

        // The next magnet matters up to twice the reach away, because both share the space between them.
        val all = magnets(finger, pixelsPerDp, span, range.reach * 2)
        val nearest = all.minByOrNull { abs(it.position - finger) }
        val distance = nearest?.let { finger - it.position } ?: 0f
        var (hold, reach) = nearest?.let { reachOf(it, all, distance, pixelsPerDp) } ?: (0f to 0f)
        if (!departed && nearest?.position == start) hold = 0f
        val position = nearest?.let { it.position + sign(distance) * attract(abs(distance), hold, reach) } ?: finger
        val snapped = nearest != null && abs(position - nearest.position) < 0.5f
        // A trembling finger must not signal the same magnet again and again.
        val signals = snapped && held != nearest.position
        if (snapped) held = nearest.position else if (held?.let { abs(position - it) > pixelsPerDp } == true) held = null
        return DragResult(position.roundToInt().coerceIn(0, length), snapped, signals)
    }

    /** The magnets around [raw], as far as [within] dp. Only the clearest ones, so that most places are free. */
    public fun magnets(raw: Float, pixelsPerDp: Float, span: IntRange, within: Float = range.reach): List<Magnet> {
        val near = max(within, range.reach) * pixelsPerDp
        val crowd = CROWD * pixelsPerDp
        val clear = detector.candidates(axis, (raw - near - crowd).toInt()..(raw + near + crowd).toInt(), coarse(span))
            .filter { it.score >= MIN_STRENGTH || it.position == 0 || it.position == length }
        return clear.filter { line ->
            clear.none {
                val gap = abs(it.position - line.position)
                val wins = it.score > line.score || it.score == line.score && it.position < line.position
                it !== line && (gap < MERGE * pixelsPerDp && wins || gap < crowd && line.score < it.score * CROWDED_OUT)
            }
        }.map { Magnet(final(it.position, span), it.score) }.filter { abs(it.position - raw) <= near }
    }

    /** Magnets close to each other share the space between them. */
    private fun reachOf(magnet: Magnet, all: List<Magnet>, distance: Float, pixelsPerDp: Float): Pair<Float, Float> {
        val gap = all.filter { it != magnet && (it.position - magnet.position) * distance > 0 }.minOfOrNull { abs(it.position - magnet.position) }
        val reach = min(range.reach * pixelsPerDp, gap?.div(2f) ?: Float.MAX_VALUE)
        // A narrow space is mostly for resting, or close lines would be hard to hit.
        return min(range.hold * pixelsPerDp, reach * MOST_HOLD) to reach
    }

    private fun startCorrection(pixelsPerDp: Float, span: IntRange): Float {
        val from = start ?: return 0f
        val all = magnets(from.toFloat(), pixelsPerDp, span, range.reach * 2)
        val nearest = all.minByOrNull { abs(it.position - from) } ?: return 0f
        val distance = (from - nearest.position).toFloat()
        if (distance == 0f) return 0f
        val (hold, reach) = reachOf(nearest, all, distance, pixelsPerDp)
        if (abs(distance) >= reach) return 0f
        return nearest.position + sign(distance) * (hold + abs(distance) * (reach - hold) / reach) - from
    }

    /** While a corner moves, both spans change all the time. Coarse steps let measurements be used again. */
    private fun coarse(span: IntRange): IntRange {
        val crossLength = detector.crossLength(axis)
        val step = max(1, crossLength / 32)
        return span.first / step * step until min(crossLength, (span.last / step + 1) * step)
    }

    private fun final(position: Int, span: IntRange) =
        if (keepsAfter == null) position else detector.withoutBlend(axis, position, span, keepsAfter)

    private companion object {
        /** Weakest line that attracts. A faint one must run along much of the crop, a clear one along an eighth. */
        const val MIN_STRENGTH = 0.12f

        /** Within this many dp, much weaker lines give way to a stronger one. */
        const val CROWD = 12f
        const val CROWDED_OUT = 0.25f

        /** Lines closer than this many dp cannot be told apart, so only the strongest attracts. */
        const val MERGE = 0.3f

        /** Largest share of the reach in which an edge rests. */
        const val MOST_HOLD = 0.75f
    }
}
