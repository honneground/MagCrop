package magcrop.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** The part of a [CropQuad] being dragged. */
public sealed interface QuadHandle {
    public data class Corner(val index: Int) : QuadHandle

    /** The side from corner [index] to the next one. */
    public data class Side(val index: Int) : QuadHandle
}

/** Result of a drag step. [justSnapped] is true only at the moment of snapping, to trigger haptics. */
public data class QuadDrag(val quad: CropQuad, val snapped: Boolean, val justSnapped: Boolean)

/** A visible boundary that a side can lie on. */
public data class LineGuide(val from: Point, val to: Point)

/**
 * The feel of dragging a corner or side of a free crop. Snaps to straight lines at any angle.
 *
 * Create a new one for each drag. [start] is the crop from before the drag, which does not hold the handle until it has left.
 * [grabbed] is where the finger took hold of a side.
 *
 * [presence] is the share of a side that a line must fill at the strong level if it does not stand out in the whole image.
 */
public class QuadSnapper(
    private val detector: EdgeDetector,
    private val handle: QuadHandle,
    private val start: CropQuad,
    private val range: MagnetRange = MagnetRange.Touch,
    private val grabbed: Point? = null,
    private val presence: Float = 0.5f,
) {
    private val image = detector.image
    private val size = ImageSize(image.width, image.height)
    private val room = start.room(size)
    private var last = start
    private var held: CropQuad? = null

    /** Whether [held] follows a boundary that was traced, which is more reliable than a line that is only near the crop. */
    private var heldBoundary = false

    /** The same for what [snap] has found last. */
    private var isBoundary = false
    private var signalled: CropQuad? = null
    private var departed = false

    /** [shift] is how far the finger has moved in image pixels, [pixelsPerDp] the image pixels per dp at the current zoom. */
    public fun drag(shift: Point, pixelsPerDp: Float, level: SnapLevel = SnapLevel.SOFT): QuadDrag {
        if (level == SnapLevel.STRONG) return jump(shift, pixelsPerDp)
        val free = move(shift)
        if (free != null) last = free
        if (level == SnapLevel.OFF || free == null) {
            held = null
            return QuadDrag(last, snapped = false, justSnapped = false)
        }
        // A corner has to be aimed at in two directions at once, so lines hold twice as far out.
        val hold = 2 * range.hold * pixelsPerDp
        val reach = (range.reach + range.hold) * pixelsPerDp
        if (distance(free, start) > reach) departed = true
        val previous = held
        val found = snap(free, reach)
            ?.takeIf { it.isUsable() && it in room && gap(it, free) <= reach && (departed || distance(it, start) > SAME_PLACE) }
        val isBetter = isBoundary && !heldBoundary
        val next = when {
            found != null && isBetter -> found
            previous == null || gap(previous, free) > reach -> found
            found == null -> previous
            // The same line measured again differs a little. Keeping the first result avoids trembling.
            distance(found, previous) <= SAME_PLACE -> previous
            gap(found, free) + min(pixelsPerDp, distance(found, previous) / 8) < gap(previous, free) -> found
            else -> previous
        }
        if (next !== previous) heldBoundary = isBoundary
        held = next
        val distance = next?.let { gap(it, free) } ?: 0f
        val snapped = next != null && distance <= hold
        val signals = snapped && next != signalled
        if (snapped) signalled = next else if (next == null) signalled = null
        // Between hold and reach, the crop gets to the line faster than the finger, without a jump.
        val quad = if (next == null || snapped) next ?: free else next.towards(free, attract(distance, hold, reach) / distance)
        return QuadDrag(quad.takeIf { it.isUsable() && it in room } ?: free, snapped, signals)
    }

    /** A place where the handle can rest at the strong level. */
    private class Rest(val lines: List<ImageLine>, val distanceTo: (Point) -> Float, val quad: () -> CropQuad?)

    private val rests: List<Rest> by lazy {
        when (handle) {
            is QuadHandle.Side -> restsOfSide(handle.index)
            is QuadHandle.Corner -> restsOfCorner(handle.index)
        }
    }
    private var resting: Rest? = null

    /** Goes straight to the visible line, or the place where two of them meet, that is nearest to the finger. Never rests in between. */
    private fun jump(shift: Point, pixelsPerDp: Float): QuadDrag {
        val from = when (handle) {
            is QuadHandle.Corner -> start.corners[handle.index]
            is QuadHandle.Side -> grabbed ?: ((start.corners[handle.index] + start.corners[(handle.index + 1) % 4]) * 0.5f)
        }
        val finger = room.nearest(from + shift)
        val nearest = rests.minByOrNull { it.distanceTo(finger) } ?: return QuadDrag(start, snapped = false, justSnapped = false)
        val previous = resting
        // Halfway between two lines, a trembling finger must not switch back and forth.
        val stays = previous != null && previous.distanceTo(finger) - nearest.distanceTo(finger) < pixelsPerDp
        val next = if (stays) previous else nearest
        resting = next
        val quad = next.quad() ?: last
        val moved = quad != last
        last = quad
        return QuadDrag(quad, snapped = true, justSnapped = moved)
    }

    /** The visible lines next to the handle, up to [within] pixels away from the finger moved by [shift]. */
    public fun guides(shift: Point, within: Float): List<LineGuide> {
        val finger = (grabbed ?: start.corners[(handle as? QuadHandle.Corner ?: return emptyList()).index]) + shift
        return rests.filter { it.distanceTo(finger) <= within }.flatMap { it.lines }.distinct().map { LineGuide(it.from, it.to) }
    }

    /** All lines that lead roughly along side [index], and the image borders. */
    private fun linesAlong(index: Int): List<ImageLine> {
        val side = (start.corners[(index + 1) % 4] - start.corners[index]).unit()
        // Until the other corners are in place, a side may point far off. Most content is roughly upright.
        val upright = if (abs(side.x) > abs(side.y)) Point(sign(side.x), 0f) else Point(0f, sign(side.y))
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        val corners = listOf(Point(0f, 0f), Point(width, 0f), Point(width, height), Point(0f, height))
        val borders = corners.indices.map { ImageLine(corners[it], corners[(it + 1) % 4], Float.MAX_VALUE, null, 0f) }
        val whole = (borders + detector.lines).filter { line ->
            val direction = (line.to - line.from).unit()
            max(abs(direction dot side), abs(direction dot upright)) >= SAME_DIRECTION
        }
        // Looking at the whole image misses borders that are short or faint next to it, but not next to the crop.
        val near = boundariesAlong(index).map { ImageLine(it.from, it.to, it.score, null, 0f) }
        return whole.filter { line -> near.none { it.isSameAs(line) } } + near.filter { line -> borders.none { it.isSameAs(line) } }
    }

    /** Boundaries next to the crop that can be seen along enough of side [index]. */
    private fun boundariesAlong(index: Int) = detector.boundariesAlong(start, index).filter { it.share >= presence }

    /** Whether both lines follow the same boundary, or one of them is a poor measurement of it. Two results for it would make the crop tremble between them. */
    private fun ImageLine.isSameAs(other: ImageLine): Boolean {
        val unit = (to - from).unit()
        val length = from.distanceTo(to)
        // Compare where both can be seen.
        val ends = listOf(other.from, other.to).map { ((it - from) dot unit).coerceIn(0f, length) }
        if (abs(ends[0] - ends[1]) < min(length, other.from.distanceTo(other.to)) / 2) return false
        val direction = (other.to - other.from).unit()
        val gaps = ends.map { direction cross (from + unit * it - other.from) }
        return gaps.all { abs(it) <= SAME_LINE } || gaps[0] * gaps[1] < 0 && gaps.all { abs(it) <= CROSSING_LINE }
    }

    private fun restsOfSide(index: Int): List<Rest> = linesAlong(index).mapNotNull { line ->
        val direction = line.to - line.from
        val quad = withSide(start, index, line.from, direction)?.inside()?.takeIf { it.isUsable() } ?: return@mapNotNull null
        // The line must be visible along a good part of the side, not only somewhere on its extension.
        val from = quad.corners[index]
        val side = quad.corners[(index + 1) % 4] - from
        val length = hypot(side.x, side.y)
        val ends = listOf(line.from, line.to).map { ((it - from) dot side) / length }
        val covered = min(length, ends.max()) - max(0f, ends.min())
        if (covered < length * MIN_COVERED) return@mapNotNull null
        val unit = direction.unit()
        Rest(listOf(line), { abs(unit cross (it - line.from)) }) {
            val exact = line.exact
            withSide(start, index, exact.from, exact.to - exact.from)?.inside()?.takeIf { it.isUsable() } ?: quad
        }
    }

    private fun restsOfCorner(index: Int): List<Rest> {
        val before = linesAlong((index + 3) % 4)
        val after = linesAlong(index)
        val towardsBefore = start.corners[(index + 3) % 4]
        val towardsAfter = start.corners[(index + 1) % 4]
        return before.flatMap { first ->
            after.mapNotNull { second ->
                val meeting = first.meet(second)?.inside() ?: return@mapNotNull null
                if (!first.startsAt(meeting, towardsBefore) || !second.startsAt(meeting, towardsAfter)) return@mapNotNull null
                val quad = start.withCorner(index, meeting).takeIf { it.isUsable() } ?: return@mapNotNull null
                Rest(listOf(first, second), meeting::distanceTo) {
                    first.exact.meet(second.exact)?.inside()?.let { start.withCorner(index, it) }?.takeIf { it.isUsable() } ?: quad
                }
            }
        }
    }

    /** Whether the line can be seen from [corner] on in the direction of [neighbour], perhaps after a short gap. */
    private fun ImageLine.startsAt(corner: Point, neighbour: Point): Boolean {
        val unit = (to - from).unit()
        val forward = if (unit dot (neighbour - corner) > 0) unit else unit * -1f
        val ends = listOf(from, to).map { (it - corner) dot forward }
        val length = ends.max() - ends.min()
        return ends.min() <= length * MAX_GAP && ends.max() >= length * MIN_COVERED
    }

    private fun ImageLine.meet(other: ImageLine) = intersection(from, to - from, other.from, other.to - other.from)
    private fun Point.unit() = this * (1 / hypot(x, y))

    /** Null if the position is clearly outside. Rounding errors are corrected. */
    private fun Point.inside(): Point? = room.nearest(this).takeIf { distanceTo(it) < SAME_PLACE }

    private fun CropQuad.inside(): CropQuad? = CropQuad(corners.map { it.inside() ?: return null })

    private fun CropQuad.towards(other: CropQuad, share: Float) =
        (0..3).fold(this) { quad, i -> quad.withCorner(i, corners[i] + (other.corners[i] - corners[i]) * share) }

    /** The largest movement of any corner that belongs to the handle. */
    private fun distance(a: CropQuad, b: CropQuad): Float = when (handle) {
        is QuadHandle.Corner -> a.corners[handle.index].distanceTo(b.corners[handle.index])
        is QuadHandle.Side -> {
            // Along the neighbouring sides, corners move further than the side itself, so measure across it.
            val from = b.corners[handle.index]
            val direction = b.corners[(handle.index + 1) % 4] - from
            val length = hypot(direction.x, direction.y)
            listOf(handle.index, (handle.index + 1) % 4).maxOf { abs(direction cross (a.corners[it] - from)) / length }
        }
    }

    /** How far the handle is from where it rests. A side turns to its boundary by itself, so only its middle has to come close. */
    private fun gap(a: CropQuad, b: CropQuad): Float = when (handle) {
        is QuadHandle.Corner -> distance(a, b)
        is QuadHandle.Side -> {
            fun middle(quad: CropQuad) = (quad.corners[handle.index] + quad.corners[(handle.index + 1) % 4]) * 0.5f
            val along = (a.corners[(handle.index + 1) % 4] - a.corners[handle.index]).unit()
            abs(along cross (middle(b) - middle(a)))
        }
    }

    /** Null if the crop would become unusable. */
    private fun move(shift: Point): CropQuad? = when (handle) {
        is QuadHandle.Corner -> {
            start.withCorner(handle.index, room.nearest(start.corners[handle.index] + shift)).takeIf { it.isUsable() }
        }
        is QuadHandle.Side -> {
            val from = start.corners[handle.index]
            val direction = start.corners[(handle.index + 1) % 4] - from
            val normal = Point(-direction.y, direction.x) * (1 / hypot(direction.x, direction.y))
            val target = shift dot normal
            fun at(offset: Float) = withSide(start, handle.index, from + normal * offset, direction)?.takeIf { it.isUsable() && it in room }
            // Goes as far as the image allows instead of stopping early.
            at(target) ?: run {
                var good = 0f
                var bad = target
                repeat(16) { ((good + bad) / 2).let { if (at(it) != null) good = it else bad = it } }
                at(good)
            }
        }
    }

    /** Replaces side [index] by the line through [point]. Its corners slide along the neighbouring sides. */
    private fun withSide(quad: CropQuad, index: Int, point: Point, direction: Point): CropQuad? {
        val (a, b, c, d) = List(4) { quad.corners[(index + it) % 4] }
        val first = intersection(point, direction, d, a - d) ?: return null
        val second = intersection(point, direction, c, b - c) ?: return null
        return quad.withCorner(index, first).withCorner((index + 1) % 4, second)
    }

    private fun snap(quad: CropQuad, reach: Float): CropQuad? = when (handle) {
        is QuadHandle.Corner -> snapCorner(quad, handle.index, reach)
        is QuadHandle.Side -> {
            val from = quad.corners[handle.index]
            val to = quad.corners[(handle.index + 1) % 4]
            val along = to - from
            val known = boundariesAlong(handle.index).mapNotNull { withSide(quad, handle.index, it.from, it.to - it.from) }
                .minByOrNull { gap(it, quad) }?.takeIf { gap(it, quad) <= reach && distance(it, quad) <= reach * MOST_TURNED }
            isBoundary = known != null
            // The ends are often rounded or belong to another side.
            known ?: image.findLine(from + along * 0.08f, to - along * 0.08f, reach, reach)
                ?.let { withSide(quad, handle.index, it.from, it.to - it.from) }
        }
    }

    /** Finds a line near each of the two sides and puts the corner where they meet. */
    private fun snapCorner(quad: CropQuad, index: Int, reach: Float): CropQuad? {
        val corner = quad.corners[index]
        var lines = listOf(quad.corners[(index + 3) % 4], quad.corners[(index + 1) % 4]).map { neighbour ->
            val side = neighbour - corner
            val length = hypot(side.x, side.y)
            // The real corner may lie up to the reach away, so look at the part of the side behind it.
            val begin = min(reach, length * 0.3f)
            val end = min(length, begin + max(MIN_SIDE, reach * 4))
            // Until the neighbouring corner is in place, the side may point far off. Most content is roughly upright.
            val upright = if (abs(side.x) > abs(side.y)) Point(sign(side.x), 0f) else Point(0f, sign(side.y))
            listOf(side * (1 / length), upright)
                .mapNotNull { image.findLine(corner + it * begin, corner + it * end, reach, reach + (end - begin) * MAX_TURN) }
                .maxByOrNull { it.score } ?: return null
        }
        var meeting = lines[0].meet(lines[1]) ?: return null
        // Measure again right next to the corner, where it matters.
        lines = lines.map { line ->
            val direction = (line.to - line.from).let { it * (1 / hypot(it.x, it.y)) }
            val length = meeting.distanceTo(line.to)
            image.findLine(meeting + direction * min(6f, length * 0.1f), meeting + direction * length, FINE_REACH, FINE_REACH) ?: line
        }
        meeting = lines[0].meet(lines[1]) ?: return null
        return quad.withCorner(index, meeting)
    }

    private fun FoundLine.meet(other: FoundLine) = intersection(from, to - from, other.from, other.to - other.from)

    private companion object {
        /** Differences up to this many pixels are measuring errors. */
        const val SAME_PLACE = 1.5f

        /** Roughly measured lines are the same up to this many pixels apart. */
        const val SAME_LINE = 6f

        /** Lines that cross each other within the crop are the same up to this many pixels apart. */
        const val CROSSING_LINE = 25f

        /** Shortest part of a side to look at. */
        const val MIN_SIDE = 80f

        /** How much a line may turn away from the current side, as a slope. */
        const val MAX_TURN = 0.3f
        const val FINE_REACH = 3f

        /** The ends of a side may be this many times further from its boundary than its middle, as the side turns to it. */
        const val MOST_TURNED = 3f

        /** Smallest cosine between a side and a line it can lie on, about 30 degrees. */
        const val SAME_DIRECTION = 0.87f

        /** Smallest share of a side along which its line must be visible. */
        const val MIN_COVERED = 0.25f

        /** Largest gap between a corner and the visible part of its line, as a share of that part. Something may be in the way. */
        const val MAX_GAP = 0.3f
    }
}

internal class FoundLine(val from: Point, val to: Point, val score: Float)

private const val SAMPLES = 48

/** Coarse search positions on each side of the expected line. */
private const val STEPS = 32

/** When searching, brightness changes count up to this value, so a long line beats a few strong spots (0 to 255). */
private const val MAX_STEP = 24f

/** Smallest average brightness change along a line. */
private const val MIN_LINE = 5f

/**
 * Finds the clearest straight brightness change near the line [from]–[to], or null if there is none.
 *
 * The ends may move sideways by up to [reachFrom] and [reachTo] pixels. Nearby lines are preferred.
 */
internal fun PixelImage.findLine(from: Point, to: Point, reachFrom: Float, reachTo: Float): FoundLine? {
    val along = to - from
    val length = hypot(along.x, along.y)
    if (length < 8f) return null
    val normal = Point(-along.y / length, along.x / length)
    val coarse = max(0.5f, max(reachFrom, reachTo) / STEPS)
    val rough = search(from, to, normal, 0f, 0f, reachFrom, reachTo, coarse, precise = false) ?: return null
    // Then find the steepest position. It takes two rounds if the first steps were large.
    val fine = max(0.25f, coarse / 6)
    val better = search(from, to, normal, rough.a, rough.b, coarse * 1.5f, coarse * 1.5f, fine, precise = true) ?: rough
    val best = if (fine > 0.25f) search(from, to, normal, better.a, better.b, fine * 1.5f, fine * 1.5f, 0.25f, precise = true) ?: better else better
    return FoundLine(from + normal * best.a, to + normal * best.b, rough.score)
}

/** Sideways positions of the two ends of a line. */
private class Ends(val a: Float, val b: Float, val score: Float)

/** Tries all lines whose ends lie around [a] and [b]. When not [precise], prefers long and nearby lines. */
private fun PixelImage.search(
    from: Point, to: Point, normal: Point, a: Float, b: Float, reachA: Float, reachB: Float, step: Float, precise: Boolean,
): Ends? {
    val countA = (reachA / step).roundToInt()
    val countB = (reachB / step).roundToInt()
    val columns = max(countA, countB) + 1
    val width = 2 * columns + 1
    // Brightness changes across the line, sampled around the straight connection of a and b.
    val changes = FloatArray(SAMPLES * width)
    val around = max(1f, step)
    val limit = if (precise) 255f else MAX_STEP
    for (i in 0 until SAMPLES) {
        val t = (i + 0.5f) / SAMPLES
        val point = from + (to - from) * t + normal * (a + (b - a) * t)
        for (k in 0 until width) {
            val offset = (k - columns) * step
            changes[i * width + k] = (brightness(point + normal * (offset + around / 2)) - brightness(point + normal * (offset - around / 2)))
                .coerceIn(-limit, limit)
        }
    }
    var best = 0f
    var bestA = 0
    var bestB = 0
    for (endA in -countA..countA) for (endB in -countB..countB) {
        var sum = 0f
        var position = columns + endA + 0.5f + (endB - endA) * 0.5f / SAMPLES
        val slope = (endB - endA).toFloat() / SAMPLES
        var row = 0
        repeat(SAMPLES) {
            sum += changes[row + position.toInt()]
            position += slope
            row += width
        }
        val strength = abs(sum) / SAMPLES
        if (strength < MIN_LINE) continue
        val score = if (precise) strength else strength * (1f - 0.4f * abs(endA) / countA)
        if (score > best) {
            best = score
            bestA = endA
            bestB = endB
        }
    }
    return if (best > 0f) Ends(a + bestA * step, b + bestB * step, best) else null
}

/** Interpolated brightness at a position, where whole numbers lie between pixels. */
private fun PixelImage.brightness(at: Point): Float {
    val x = (at.x - 0.5f).coerceIn(0f, width - 1f)
    val y = (at.y - 0.5f).coerceIn(0f, height - 1f)
    val left = min(floor(x).toInt(), max(0, width - 2))
    val top = min(floor(y).toInt(), max(0, height - 2))
    val right = min(left + 1, width - 1)
    val bottom = min(top + 1, height - 1)
    val fx = x - left
    val fy = y - top
    return (gray(left, top) * (1 - fx) + gray(right, top) * fx) * (1 - fy) + (gray(left, bottom) * (1 - fx) + gray(right, bottom) * fx) * fy
}

private fun PixelImage.gray(x: Int, y: Int): Float {
    val pixel = argb[y * width + x]
    return ((pixel shr 16 and 0xFF) * 77 + (pixel shr 8 and 0xFF) * 150 + (pixel and 0xFF) * 29) / 256f
}
