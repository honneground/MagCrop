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

/**
 * The feel of dragging a corner or side of a free crop. Snaps to straight lines at any angle.
 *
 * Create a new one for each drag. [start] is the crop from before the drag, which does not hold the handle until it has left.
 */
public class QuadSnapper(
    private val image: PixelImage,
    private val handle: QuadHandle,
    private val start: CropQuad,
    private val range: MagnetRange = MagnetRange.Touch,
) {
    public constructor(detector: EdgeDetector, handle: QuadHandle, start: CropQuad, range: MagnetRange = MagnetRange.Touch) :
        this(detector.image, handle, start, range)

    private val size = ImageSize(image.width, image.height)
    private var last = start
    private var held: CropQuad? = null
    private var signalled: CropQuad? = null
    private var departed = false

    /** [shift] is how far the finger has moved in image pixels, [pixelsPerDp] the image pixels per dp at the current zoom. */
    public fun drag(shift: Point, pixelsPerDp: Float, level: SnapLevel = SnapLevel.SOFT): QuadDrag {
        val free = move(shift)
        if (free != null) last = free
        if (level == SnapLevel.OFF || free == null) {
            held = null
            return QuadDrag(last, snapped = false, justSnapped = false)
        }
        // A corner has to be aimed at in two directions at once, so lines hold twice as far out.
        // Slanted lines cannot be listed in advance, so even the strong level only pulls from further away.
        val strength = if (level == SnapLevel.STRONG) STRONGER else 1f
        val hold = 2 * range.hold * strength * pixelsPerDp
        val reach = (range.reach + range.hold) * strength * pixelsPerDp
        if (distance(free, start) > reach) departed = true
        val previous = held
        val found = snap(free, reach)
            ?.takeIf { it.isUsable() && it.fits(size) && distance(it, free) <= reach && (departed || distance(it, start) > SAME_PLACE) }
        val next = when {
            previous == null || distance(previous, free) > reach -> found
            found == null -> previous
            // The same line measured again differs a little. Keeping the first result avoids trembling.
            distance(found, previous) <= SAME_PLACE -> previous
            distance(found, free) + min(pixelsPerDp, distance(found, previous) / 8) < distance(previous, free) -> found
            else -> previous
        }
        held = next
        val distance = next?.let { distance(it, free) } ?: 0f
        val snapped = next != null && distance <= hold
        val signals = snapped && next != signalled
        if (snapped) signalled = next else if (next == null) signalled = null
        // Between hold and reach, the crop gets to the line faster than the finger, without a jump.
        val quad = if (next == null || snapped) next ?: free else next.towards(free, attract(distance, hold, reach) / distance)
        return QuadDrag(quad.takeIf { it.isUsable() && it.fits(size) } ?: free, snapped, signals)
    }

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

    /** Null if the crop would become unusable. */
    private fun move(shift: Point): CropQuad? = when (handle) {
        is QuadHandle.Corner -> {
            val corner = start.corners[handle.index] + shift
            start.withCorner(handle.index, Point(corner.x.coerceIn(0f, size.width.toFloat()), corner.y.coerceIn(0f, size.height.toFloat())))
                .takeIf { it.isUsable() }
        }
        is QuadHandle.Side -> {
            val from = start.corners[handle.index]
            val direction = start.corners[(handle.index + 1) % 4] - from
            val normal = Point(-direction.y, direction.x) * (1 / hypot(direction.x, direction.y))
            val target = shift dot normal
            fun at(offset: Float) = withSide(start, handle.index, from + normal * offset, direction)?.takeIf { it.isUsable() && it.fits(size) }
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
            // The ends are often rounded or belong to another side.
            image.findLine(from + along * 0.08f, to - along * 0.08f, reach, reach)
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

        /** How much further lines pull at the strong level. */
        const val STRONGER = 1.5f

        /** Shortest part of a side to look at. */
        const val MIN_SIDE = 80f

        /** How much a line may turn away from the current side, as a slope. */
        const val MAX_TURN = 0.3f
        const val FINE_REACH = 3f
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
