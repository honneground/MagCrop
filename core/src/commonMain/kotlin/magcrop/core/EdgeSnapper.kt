package magcrop.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** Result of a drag step. [justSnapped] is true only at the moment of snapping, to trigger haptics. */
public data class DragResult(val position: Int, val snapped: Boolean, val justSnapped: Boolean)

/** How much edges are drawn to boundaries. */
public enum class SnapLevel {
    /** Edges rest only on boundaries and image borders, never in between. */
    STRONG,

    /** Edges follow the finger and are attracted by boundaries close to it. */
    SOFT,

    /** Edges stop anywhere. */
    OFF,
}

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
 * The feel of dragging one crop edge, depending on the [SnapLevel].
 *
 * Create a new one for each drag. [start] is the edge's original position, which does not hold it until it has left.
 * [keepsAfter] is true for left and top edges and false for the others, so that half-covered pixels stay outside the crop.
 * [presence] is the share of the crop that a line inside a picture must fill, with or without gaps.
 */
public class EdgeSnapper(
    private val detector: EdgeDetector,
    private val axis: Axis,
    private val length: Int,
    private val start: Int? = null,
    private val keepsAfter: Boolean? = null,
    private val range: MagnetRange = MagnetRange.Touch,
    private val presence: Float = 0.5f,
) {
    private var held: Int? = null
    private var departed = start == null
    private var correction: Float? = null

    /**
     * [raw] is the image coordinate under the finger, [pixelsPerDp] the image pixels per dp at the current zoom,
     * and [span] the range the rectangle covers in the other direction. The edge must stay within [limits].
     */
    public fun drag(
        raw: Float,
        pixelsPerDp: Float,
        span: IntRange,
        level: SnapLevel = SnapLevel.SOFT,
        limits: IntRange = 0..length,
    ): DragResult = when (level) {
        SnapLevel.STRONG -> jump(raw, pixelsPerDp, span, limits)
        SnapLevel.SOFT -> follow(raw, pixelsPerDp, span)
        SnapLevel.OFF -> {
            held = null
            DragResult(raw.roundToInt().coerceIn(0, length), snapped = false, justSnapped = false)
        }
    }

    /** Goes straight to the magnet nearest to the finger. */
    private fun jump(raw: Float, pixelsPerDp: Float, span: IntRange, limits: IntRange): DragResult {
        val finger = raw.coerceIn(limits.first.toFloat(), limits.last.toFloat())
        var within = SEARCH * pixelsPerDp
        var all: List<Magnet>
        do {
            all = magnets(finger, pixelsPerDp, span, within / pixelsPerDp, SnapLevel.STRONG).filter { it.position in limits }
            within *= 2
        } while (all.isEmpty() && within < 4 * length)
        val nearest = all.minByOrNull { abs(it.position - finger) }?.position
            // Can only happen if the opposite edge leaves no room.
            ?: return DragResult(start ?: finger.roundToInt(), snapped = false, justSnapped = false)
        val previous = held?.takeIf { it in limits }
        // Halfway between two magnets, a trembling finger must not switch back and forth.
        val stays = previous != null && previous != nearest &&
            abs(previous - finger) - abs(nearest - finger) < min(STICKY * pixelsPerDp, abs(previous - nearest) / 4f)
        val position = if (stays) previous else nearest
        val signals = position != (held ?: start)
        held = position
        return DragResult(position, snapped = true, justSnapped = signals)
    }

    /**
     * The next boundary after [position] in [direction], which is 1 or -1, or null if there is none within [limits].
     *
     * Also finds boundaries that lie too close together to be told apart while dragging.
     */
    public fun next(position: Int, direction: Int, span: IntRange, limits: IntRange = 0..length): Int? {
        var within = SEARCH
        while (true) {
            find(position.toFloat(), 1f, span, within, ANY).map { it.position }
                .filter { (it - position) * direction > 0 && it in limits }
                .minByOrNull { abs(it - position) }?.let { return it }
            if (within >= length) return null
            within *= 2
        }
    }

    /** Follows the finger, except close to clear boundaries, which attract the edge. */
    private fun follow(raw: Float, pixelsPerDp: Float, span: IntRange): DragResult {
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

    /**
     * The magnets around [raw], as far as [within] dp.
     *
     * At the soft level only the clearest ones, so that most places are free. The strong level also needs faint
     * ones, because an edge could not get to them otherwise.
     */
    public fun magnets(raw: Float, pixelsPerDp: Float, span: IntRange, within: Float = range.reach, level: SnapLevel = SnapLevel.SOFT): List<Magnet> {
        return find(raw, pixelsPerDp, span, within, if (level == SnapLevel.STRONG) FAINT else CLEAR)
    }

    private fun find(raw: Float, pixelsPerDp: Float, span: IntRange, within: Float, rule: Rule): List<Magnet> {
        val near = max(within, range.reach) * pixelsPerDp
        val crowd = rule.crowd * pixelsPerDp
        val lines = detector.candidates(axis, (raw - near - crowd).toInt()..(raw + near + crowd).toInt(), coarse(span))
            .mapNotNull { if (it.position == 0 || it.position == length) it else withoutPictures(it, span, rule.minRun) }
            .filter { it.score >= rule.minStrength }
        val clear = withPictureSides(lines, span)
        return clear.filter { line ->
            clear.none {
                val gap = abs(it.position - line.position)
                val wins = it.score > line.score || it.score == line.score && it.position < line.position
                it !== line && (gap < MERGE * pixelsPerDp && wins || gap < crowd && line.score < it.score * rule.crowdedOut)
            }
        }.map { Magnet(final(it.position, span), it.score) }.filter { abs(it.position - raw) <= near }
    }

    /** Borders of pictures attract edges even where they are faint, or only a small part of the crop touches them. */
    private fun withPictureSides(lines: List<SnapCandidate>, span: IntRange): List<SnapCandidate> {
        val result = lines.toMutableList()
        for (picture in detector.pictures) for (edge in CropEdge.entries) {
            val position = picture[edge]
            if (edge.axis != axis || position == 0 || position == length) continue
            val along = picture.spanAlong(edge)
            val shared = min(along.last, span.last) - max(along.first, span.first) + 1
            if (shared < min(along.last - along.first, span.last - span.first) / 2) continue
            // What was measured along the crop is more precise.
            val known = result.filter { abs(it.position - position) <= SAME_LINE }.maxByOrNull { it.score }
            if (known != null) result -= known
            result += SnapCandidate(known?.position ?: position, max(known?.score ?: 0f, PICTURE_STRENGTH))
        }
        return result
    }

    /**
     * Leaves out the parts of a [line] that belong to the content of a picture, unless they fill much of the [span].
     *
     * So texture does not attract an edge that crosses the whole image, but a line in a photo does once the crop
     * has been narrowed to where it runs. Null if nothing remains that is unbroken for at least [minRun] of the span.
     */
    private fun withoutPictures(line: SnapCandidate, span: IntRange, minRun: Float): SnapCandidate? {
        val crossed = detector.surePictures.map { if (axis == Axis.VERTICAL) (it.left..it.right) to (it.top until it.bottom) else (it.top..it.bottom) to (it.left until it.right) }
            .filter { (across, _) -> line.position in across }.map { it.second }
        if (crossed.isEmpty() && minRun == 0f) return line
        val last = min(span.last, detector.crossLength(axis) - 1)
        val length = last - span.first + 1
        val runs = detector.runs(axis, line.position)
            .map { it to min(it.last, last) - max(it.first, span.first) + 1 }.filter { it.second > 0 }
        val texture = crossed.flatMap { picture ->
            val inside = runs.filter { (run, _) -> run.first >= picture.first - SAME_LINE && run.last <= picture.last + SAME_LINE }
            if (inside.sumOf { it.second } < length * presence) inside else emptyList()
        }
        val kept = runs - texture.toSet()
        if (kept.none { it.second >= length * minRun }) return null
        return if (kept.size == runs.size) line else line.copy(score = line.score * kept.sumOf { it.second } / runs.sumOf { it.second })
    }

    /** Where along the [span] the boundary at [position] is best seen: the middle of its longest part. Null if there is none. */
    public fun visibleAt(position: Int, span: IntRange): Int? {
        // Leaving out half-covered pixels has moved the edge by up to one pixel.
        val parts = (position - 1..position + 1).filter { it in 1 until length }.flatMap { detector.runs(axis, it) }.ifEmpty {
            detector.pictures.flatMap { picture ->
                CropEdge.entries.filter { it.axis == axis && abs(picture[it] - position) <= SAME_LINE }.map(picture::spanAlong)
            }
        }
        return parts.map { max(it.first, span.first)..min(it.last, span.last) }.filterNot { it.isEmpty() }
            .maxByOrNull { it.last - it.first }?.let { (it.first + it.last + 1) / 2 }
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

    /**
     * Which lines become magnets.
     *
     * They need [minStrength] and an unbroken part of at least [minRun] of the crop, and give way to a stronger one within [crowd] dp if they only have [crowdedOut] of its strength.
     */
    private class Rule(val minStrength: Float, val minRun: Float, val crowd: Float, val crowdedOut: Float)

    private companion object {
        /** A faint line must run along much of the crop, a clear one along an eighth. */
        val CLEAR = Rule(minStrength = 0.12f, minRun = 0f, crowd = 12f, crowdedOut = 0.25f)

        /** Faint lines count, but not the short strokes of icons and text. */
        val FAINT = Rule(minStrength = 0.03f, minRun = 0.08f, crowd = 6f, crowdedOut = 0.1f)

        /** Everything there is, for single steps. */
        val ANY = Rule(minStrength = 0.03f, minRun = 0f, crowd = 6f, crowdedOut = 0.1f)

        /** Strength of the border of a picture, as clear as a card's. */
        const val PICTURE_STRENGTH = 0.6f

        /** Difference in pixels up to which two positions belong to the same line. */
        const val SAME_LINE = 3

        /** Lines closer than this many dp cannot be told apart, so only the strongest attracts. */
        const val MERGE = 0.3f

        /** Largest share of the reach in which an edge rests. */
        const val MOST_HOLD = 0.75f

        /** How far to look for the nearest magnet at first, in dp. Doubles until there is one. */
        const val SEARCH = 32f

        /** Another magnet must be closer by this many dp before a strongly held edge switches to it. */
        const val STICKY = 1f
    }
}
