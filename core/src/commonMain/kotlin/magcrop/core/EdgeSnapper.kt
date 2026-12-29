package magcrop.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Result of a drag step. [justSnapped] is true only at the moment of snapping, to trigger haptics.
 *
 * [matches] tells whether the boundary can be seen along most of the crop, and not only next to a small part of it.
 */
public data class DragResult(val position: Int, val snapped: Boolean, val justSnapped: Boolean, val matches: Boolean = snapped)

/** How much edges are drawn to boundaries. */
public enum class SnapLevel {
    /** Edges rest only on boundaries and image borders, never in between. */
    STRONG,

    /** Edges follow the finger and are attracted by boundaries close to it. */
    SOFT,

    /** Edges stop anywhere. */
    OFF,
}

/**
 * A boundary that attracts edges. [strength] is up to 1 for a clear line along the whole crop.
 *
 * If the boundary leans, [line] tells where it lies, and [position] is where an upright edge touches it from the inside.
 * It then attracts from everywhere between there and its [other] end.
 */
public data class Magnet(val position: Int, val strength: Float, val line: LineGuide? = null, val other: Int = position)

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
    private var farthest = 0f
    private var firstSpan: IntRange? = null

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
        val nearest = all.minByOrNull { it.distanceTo(finger, pixelsPerDp) }
            // Can only happen if the opposite edge leaves no room.
            ?: return DragResult(start ?: finger.roundToInt(), snapped = false, justSnapped = false)
        val previous = held?.takeIf { it in limits }
        val previousDistance = all.filter { it.position == previous }.minOfOrNull { it.distanceTo(finger, pixelsPerDp) } ?: abs((previous ?: 0) - finger)
        // Halfway between two magnets, a trembling finger must not switch back and forth.
        val stays = previous != null && previous != nearest.position &&
            previousDistance - nearest.distanceTo(finger, pixelsPerDp) < min(STICKY * pixelsPerDp, abs(previous - nearest.position) / 4f)
        val position = if (stays) previous else nearest.position
        val signals = position != (held ?: start)
        held = position
        return DragResult(position, snapped = true, justSnapped = signals, matches = isVisibleAlong(position, span))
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
        val first = correction ?: startCorrection(pixelsPerDp, span).also { correction = it }
        farthest = max(farthest, abs(raw - (start ?: 0)))
        // Next to a leaning boundary, that can be a lot. It fades while the finger moves away, or the edge would miss the boundary later.
        val offset = if (abs(first) <= range.reach * pixelsPerDp / 2) first else first * max(0f, 1 - farthest / (3 * abs(first)))
        val finger = raw + offset
        if (start != null && abs(finger - start) > range.reach * pixelsPerDp) departed = true

        // The next magnet matters up to twice the reach away, because both share the space between them.
        val all = magnets(finger, pixelsPerDp, span, range.reach * 2)
        val nearest = all.minByOrNull { it.distanceTo(finger, pixelsPerDp) }
        val distance = nearest?.let { finger - it.position } ?: 0f
        var (hold, reach) = nearest?.let { reachOf(it, all, distance, pixelsPerDp) } ?: (0f to 0f)
        if (!departed && nearest?.position == start) hold = 0f
        val position = nearest?.let { it.position + sign(distance) * attract(abs(distance), hold, reach) } ?: finger
        val snapped = nearest != null && abs(position - nearest.position) < 0.5f
        // A trembling finger must not signal the same magnet again and again.
        val signals = snapped && held != nearest.position
        if (snapped) held = nearest.position else if (held?.let { abs(position - it) > pixelsPerDp } == true) held = null
        return DragResult(position.roundToInt().coerceIn(0, length), snapped, signals, snapped && isVisibleAlong(nearest.position, span))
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
        // An upright line fits only a short piece of a leaning boundary, and there are many such pieces next to each other.
        val leaning = leaning(span)
        val upright = withPictureSides(if (leaning.isEmpty()) lines else lines.mapNotNull { it.beside(leaning, span, rule) }, span)
            .map { Magnet(it.position, it.score) }
        val clear = upright + leaning.filter { it.share >= presence }.map { Magnet(it.innermost(span, inside = true), it.score, LineGuide(it.from, it.to), it.innermost(span, inside = false)) }
        return clear.filter { magnet ->
            clear.none {
                val gap = abs(it.position - magnet.position)
                val wins = it.strength > magnet.strength || it.strength == magnet.strength && it.position < magnet.position
                it !== magnet && (gap < MERGE * pixelsPerDp && wins || gap < crowd && magnet.strength < it.strength * rule.crowdedOut)
            }
        }.map { if (it.line == null) it.copy(position = final(it.position, span)).let { moved -> moved.copy(other = moved.position) } else it }
            .filter { raw in min(it.position, it.other) - near..max(it.position, it.other) + near }
    }

    private val runs = HashMap<Int, List<IntRange>>()

    /** The same few lines are needed again at every step of a drag. */
    private fun runs(position: Int): List<IntRange> = runs.getOrPut(position) { detector.runs(axis, position) }

    /** How far the finger is from where it is attracted. Next to a leaning boundary, it can be anywhere along the way that the boundary moves. */
    private fun Magnet.distanceTo(finger: Float, pixelsPerDp: Float): Float {
        val direct = abs(finger - position)
        val depth = depth(pixelsPerDp)
        val beyond = (finger - position) * sign((other - position).toFloat())
        // An upright line that is even closer wins.
        return if (depth == 0f || beyond <= 0) direct else max(min(direct, range.hold * pixelsPerDp), beyond - depth)
    }

    private fun Magnet.depth(pixelsPerDp: Float) = min(abs(other - position).toFloat(), DEEPEST * pixelsPerDp)

    /** Boundaries that lean too much for an upright line to follow them. */
    private fun leaning(span: IntRange): List<Boundary> {
        latest?.let { (of, found) -> if (of == span) return found }
        val exact = span == (firstSpan ?: span.also { firstSpan = it })
        val all = detector.boundaries(axis, span, EdgeDetector.UPRIGHT, exact)
        // What was found for almost the same span has already been checked.
        latest?.let { (_, found) -> if (all === checked) return found.also { latest = span to it } }
        checked = all
        return all.filter { it.lean >= LEAST_LEAN && abs(it.slope) <= EdgeDetector.UPRIGHT && it.stalled <= min(MOST_STALLED, it.lean * 0.4f) && !it.isUpright(span) }.also { latest = span to it }
    }

    private var checked: List<Boundary>? = null
    private var latest: Pair<IntRange, List<Boundary>>? = null

    /** Whether an upright line can be seen along most of this boundary just as clearly. Then it only seems to lean, as something else continues it. */
    private fun Boundary.isUpright(span: IntRange): Boolean {
        val used = positions.indices.filter { seen[it] }
        val across = floor(used.minOf { positions[it] }).toInt() - 1..ceil(used.maxOf { positions[it] }).toInt() + 1
        return detector.candidates(axis, across, span).filter { it.position in 1 until length && it.score >= score * AS_CLEAR }.any { line ->
            val visible = runs(line.position)
            used.count { index -> visible.any { at(index).toInt() in it } } >= used.size * MOSTLY_UPRIGHT
        }
    }

    /** Leaves out the parts of this line that belong to [leaning] boundaries. Null if too little of it remains. */
    private fun SnapCandidate.beside(leaning: List<Boundary>, span: IntRange, rule: Rule): SnapCandidate? {
        if (position == 0 || position == length) return this
        val near = leaning.filter { boundary -> boundary.positions.any { abs(it - position) <= BLURRED } }
        if (near.isEmpty()) return this
        val runs = runs(position)
        val visible = near[0].positions.indices.filter { index -> near[0].at(index).toInt().let { at -> at in span && runs.any { at in it } } }
        val rest = visible.filter { index -> near.none { abs(it.positions[index] - position) <= BLURRED } }
        if (rest.size == visible.size) return this
        var longest = 0
        var inRow = 0
        rest.forEachIndexed { i, index ->
            inRow = if (i > 0 && rest[i - 1] == index - 1) inRow + 1 else 1
            longest = max(longest, inRow)
        }
        if (rest.size < visible.size * MOSTLY_BESIDE || longest < near[0].positions.size * max(rule.minRun, LEAST_REST)) return null
        return copy(score = score * rest.size / visible.size).takeIf { it.score >= rule.minStrength }
    }

    /** Where an upright edge has to be so that the crop reaches up to this boundary, but nowhere beyond it. If not [inside], where the crop reaches all of it. */
    private fun Boundary.innermost(span: IntRange, inside: Boolean = true): Int {
        val visible = positions.indices.filter { seen[it] && at(it).toInt() in span }.ifEmpty { positions.indices.filter { seen[it] } }
            .map { positions[it] }.sorted()
        // The very last one may be a mistake.
        return when (keepsAfter?.let { it == inside }) {
            true -> ceil(visible[max(0, visible.size - 2)]).toInt()
            false -> floor(visible[min(1, visible.size - 1)]).toInt()
            null -> visible[visible.size / 2].roundToInt()
        }.coerceIn(0, length)
    }

    /** The leaning boundary that holds an edge at [position], if any. */
    private fun leaningAt(position: Int, span: IntRange): Boundary? =
        leaning(span).filter { it.share >= presence && it.innermost(span) == position }.maxByOrNull { it.score }

    /** Whether the boundary at [position] can be seen along at least half of the [span]. */
    private fun isVisibleAlong(position: Int, span: IntRange): Boolean {
        if (position == 0 || position == length || leaningAt(position, span) != null) return true
        val covered = partsAt(position).map { max(it.first, span.first)..min(it.last, span.last) }.filterNot { it.isEmpty() }.sortedBy { it.first }
        var sum = 0
        var end = span.first
        for (part in covered) {
            sum += max(0, part.last + 1 - max(end, part.first))
            end = max(end, part.last + 1)
        }
        return sum >= (min(span.last, detector.crossLength(axis) - 1) - span.first + 1) * MATCHING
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
        val runs = runs(line.position)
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
        leaningAt(position, span)?.let { boundary ->
            // Where the edge touches it.
            return boundary.positions.indices.filter { boundary.seen[it] }.minBy { abs(boundary.positions[it] - position) }
                .let { boundary.at(it).toInt().coerceIn(span.first, span.last) }
        }
        return partsAt(position).map { max(it.first, span.first)..min(it.last, span.last) }.filterNot { it.isEmpty() }
            .maxByOrNull { it.last - it.first }?.let { (it.first + it.last + 1) / 2 }
    }

    /** The parts of the image, across the edge's direction, where a boundary at [position] can be seen. */
    private fun partsAt(position: Int): List<IntRange> =
        // Leaving out half-covered pixels has moved the edge by up to one pixel.
        (position - 1..position + 1).filter { it in 1 until length }.flatMap { detector.runs(axis, it) }.ifEmpty {
            detector.pictures.flatMap { picture ->
                CropEdge.entries.filter { it.axis == axis && abs(picture[it] - position) <= SAME_LINE }.map(picture::spanAlong)
            }
        }

    /** Magnets close to each other share the space between them. */
    private fun reachOf(magnet: Magnet, all: List<Magnet>, distance: Float, pixelsPerDp: Float): Pair<Float, Float> {
        val gap = all.filter { it != magnet && (it.position - magnet.position) * distance > 0 }.minOfOrNull { abs(it.position - magnet.position) }
        val depth = if ((magnet.other - magnet.position) * distance > 0) magnet.depth(pixelsPerDp) else 0f
        // Coming from outside, the edge has to catch up with more, so it needs more room.
        val reach = min(depth * 1.5f + range.reach * pixelsPerDp, gap?.div(if (depth > 0) 1.2f else 2f) ?: Float.MAX_VALUE)
        // A narrow space is mostly for resting, or close lines would be hard to hit.
        return min(depth + range.hold * pixelsPerDp, reach * MOST_HOLD) to reach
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

        /** A boundary leans if it moves sideways by at least this many pixels. */
        const val LEAST_LEAN = 4f

        /** It must not stay in place for longer than it takes to move by this many pixels. */
        const val MOST_STALLED = 2.5f

        /** It attracts a finger up to this many dp outside of where the edge can rest. */
        const val DEEPEST = 16f

        /** In photos, a boundary is seen up to this many pixels beside where it really is. */
        const val BLURRED = 7f

        /** Share of a boundary along which an upright line must be visible as well, so that it does not count as leaning. */
        const val MOSTLY_UPRIGHT = 0.6f

        /** Because of blur, an upright line next to a leaning boundary can be seen as well, but less clearly than this share. */
        const val AS_CLEAR = 0.7f

        /** Share of a line that must lie beside the leaning boundaries that it touches, or it is only a piece of them. */
        const val MOSTLY_BESIDE = 0.5f

        /** Share of the crop that a line must fill without a gap beside the leaning boundaries that it touches. */
        const val LEAST_REST = 0.08f

        /** Share of the crop along which a boundary must be visible to match it. */
        const val MATCHING = 0.5f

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
