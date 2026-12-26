package magcrop.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Finds the board, page or screen around a point in a photo, so one tap can select it at any angle.
 *
 * A straight line alone says little, because writing has lines too. But writing has the same surface on both
 * sides, while a border separates two different ones. The idea comes from AutoCrop2, the project before this one.
 */
public class QuadFinder(private val detector: EdgeDetector) {
    private val image = detector.image
    private val size = ImageSize(image.width, image.height)
    private val longest = max(image.width, image.height)
    private val borders by lazy { detector.lines.mapNotNull { borderAlong(it.exact) } }

    /**
     * Returns the smallest area around [point] with a border on all four sides, or null if there is none.
     *
     * Where the area is cut off by the image border, the missing side is placed outside the image. See [complete].
     *
     * With [beyond], only areas that contain it and are clearly larger count. Tapping again can then step outwards.
     */
    public fun find(point: Point, beyond: CropQuad? = null): CropQuad? {
        if (point.x < 0 || point.y < 0 || point.x >= size.width || point.y >= size.height) return null
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        val (flat, steep) = borders.partition { abs(it.unit.x) > abs(it.unit.y) }
        fun nearest(sides: List<Border>, before: Boolean, position: (Border) -> Float, imageBorder: Border) =
            sides.map { it to position(it) }.filter { (_, at) -> if (before) at < 0 else at > 0 }
                .sortedBy { abs(it.second) }.take(MAX_SIDES).map { it.first } + imageBorder
        // Distances from the point straight up or down, and to the left or right.
        val rise = { side: Border -> side.at.y + (point.x - side.at.x) * side.unit.y / side.unit.x - point.y }
        val run = { side: Border -> side.at.x + (point.y - side.at.y) * side.unit.x / side.unit.y - point.x }
        val tops = nearest(flat, true, rise, Border(Point(0f, 0f), Point(1f, 0f)))
        val bottoms = nearest(flat, false, rise, Border(Point(0f, height), Point(1f, 0f)))
        val lefts = nearest(steep, true, run, Border(Point(0f, 0f), Point(0f, 1f)))
        val rights = nearest(steep, false, run, Border(Point(width, 0f), Point(0f, 1f)))

        var best: CropQuad? = null
        var bestCost = Float.MAX_VALUE
        val shortest = min(width, height) / MIN_SHARE
        for (top in tops) for (left in lefts) {
            val topLeft = top.meet(left) ?: continue
            for (right in rights) {
                val topRight = top.meet(right) ?: continue
                val topCost = top.cost(topLeft, topRight) ?: continue
                val open = listOf(top, left, right).count { it.isImageBorder }
                for (bottom in bottoms) {
                    if (open + (if (bottom.isImageBorder) 1 else 0) > MAX_IMAGE_BORDERS) continue
                    val bottomLeft = bottom.meet(left) ?: continue
                    val bottomRight = bottom.meet(right) ?: continue
                    val quad = CropQuad(listOf(topLeft, topRight, bottomRight, bottomLeft))
                    val area = quad.area
                    if (area >= bestCost) continue
                    val bottomCost = bottom.cost(bottomLeft, bottomRight) ?: continue
                    val leftCost = left.cost(topLeft, bottomLeft) ?: continue
                    val rightCost = right.cost(topRight, bottomRight) ?: continue
                    val cost = area * (1 + topCost + bottomCost + leftCost + rightCost)
                    if (cost >= bestCost) continue
                    if (!quad.isUsable(shortest) || !quad.contains(point)) continue
                    val complete = complete(quad, listOf(top, right, bottom, left))
                    if (beyond != null && (complete.area < beyond.area * MIN_GROWTH || !beyond.corners.all { complete.contains(it, SAME) })) continue
                    best = complete
                    bestCost = cost
                }
            }
        }
        return best
    }

    /**
     * Replaces sides that lie on the image border by the ones the area would have if it went on just beyond the image.
     *
     * The image border cuts the area at some angle, so straightening with it would leave the content skewed. But the area is
     * a rectangle seen by a camera. The neighbouring sides show where parallel lines meet, and with the usual focal length
     * that tells where the lines at right angles to them meet. The new side leads there and leaves nothing visible out.
     */
    private fun complete(quad: CropQuad, sides: List<Border>): CropQuad {
        if (sides.none { it.isImageBorder }) return quad
        val lines = sides.indices.map { index ->
            val side = sides[index]
            if (side.isImageBorder) sideBeyond(quad, sides, index) ?: (side.at to side.unit) else side.at to side.unit
        }
        val corners = lines.indices.map { index ->
            val (before, after) = lines[(index + 3) % 4] to lines[index]
            intersection(before.first, before.second, after.first, after.second) ?: return quad
        }
        return CropQuad(corners).takeIf { it.isUsable() && it.fits(size) } ?: quad
    }

    /** A point and the direction of the side, or null if the image border is the best guess. */
    private fun sideBeyond(quad: CropQuad, sides: List<Border>, index: Int): Pair<Point, Point>? {
        val center = Point(size.width / 2f, size.height / 2f)
        // A line as a, b, c with ax + by + c = 0, and a point as x, y, w, both measured from the centre. Points at infinity have w = 0.
        fun line(side: Border) = floatArrayOf(-side.unit.y, side.unit.x, (center - side.at) dot Point(-side.unit.y, side.unit.x))
        val before = sides[(index + 3) % 4]
        val after = sides[(index + 1) % 4]
        val opposite = sides[(index + 2) % 4]
        val target = if (!before.isImageBorder && !after.isImageBorder) {
            val vanishing = cross(line(before), line(after))
            val focal = longest * FOCAL
            val horizon = floatArrayOf(vanishing[0] / focal / focal, vanishing[1] / focal / focal, vanishing[2])
            // Without any side in this direction, assume that the camera is not turned that way.
            cross(if (opposite.isImageBorder) floatArrayOf(vanishing[0], vanishing[1], 0f) else line(opposite), horizon)
        } else if (!opposite.isImageBorder) {
            floatArrayOf(opposite.unit.x, opposite.unit.y, 0f)
        } else {
            return null
        }
        val ends = listOf(quad.corners[index], quad.corners[(index + 1) % 4])
        val old = ends[1] - ends[0]
        for ((end, other) in listOf(ends, ends.reversed())) {
            val from = end - center
            var direction = Point(target[0] - from.x * target[2], target[1] - from.y * target[2])
            val length = hypot(direction.x, direction.y)
            if (length < 1e-6f) return null
            direction *= (if (direction dot old < 0) -1 else 1) / length
            if ((direction dot old) < MAX_TURN * hypot(old.x, old.y)) return null
            // The visible part must stay inside, which is to the right of a clockwise side.
            if (direction cross (other - end) >= 0) return end to direction
        }
        return null
    }

    private fun cross(a: FloatArray, b: FloatArray) =
        floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

    /** Null if they meet clearly outside the image. */
    private fun Border.meet(other: Border): Point? {
        val meeting = intersection(at, unit, other.at, other.unit) ?: return null
        val inside = Point(meeting.x.coerceIn(0f, size.width.toFloat()), meeting.y.coerceIn(0f, size.height.toFloat()))
        return inside.takeIf { it.distanceTo(meeting) < SAME }
    }

    /**
     * A line across the whole image through [at]. [differs] counts the places before each sample where it separates
     * two surfaces, and is null for the image borders. The first sample is at [start], and [extra] makes areas beside it count as larger.
     */
    private inner class Border(
        val at: Point, val unit: Point, private val differs: IntArray? = null,
        private val start: Float = 0f, private val step: Float = 0f, private val extra: Float = 0f,
    ) {
        val isImageBorder get() = differs == null

        /** Grows with the share of the side that shows no border. Null if that is too much. */
        fun cost(from: Point, to: Point): Float? {
            if (differs == null) return IMAGE_BORDER_COST
            val a = (from - at) dot unit
            val b = (to - at) dot unit
            // Other borders disturb the measurement near the corners.
            val inset = abs(b - a) * 0.04f
            val first = ((min(a, b) + inset - start) / step).toInt().coerceIn(0, SAMPLES)
            val last = ((max(a, b) - inset - start) / step).toInt().coerceIn(0, SAMPLES)
            if (last <= first) return null
            val share = (differs[last] - differs[first]).toFloat() / (last - first)
            return if (share < MIN_BORDER) null else extra + (1 - share) * GAP_COST
        }
    }

    /** Null if the visible part of the line has the same surface on both sides, like writing. */
    private fun borderAlong(line: ImageLine): Border? {
        val length = line.from.distanceTo(line.to)
        val unit = (line.to - line.from) * (1 / length)
        // Where the line enters and leaves the image, measured from its visible start.
        val ranges = listOf(Triple(line.from.x, unit.x, size.width), Triple(line.from.y, unit.y, size.height))
            .filter { it.second != 0f }
            .map { (at, speed, end) -> min(-at / speed, (end - at) / speed) to max(-at / speed, (end - at) / speed) }
        val start = ranges.maxOf { it.first }
        val step = (ranges.minOf { it.second } - start) / SAMPLES
        val away = Point(-unit.y, unit.x) * max(3f, longest * AWAY)
        fun center(sample: Int) = start + (sample + 0.5f) * step
        fun strips(sample: Int) = (line.from + unit * center(sample)).let { listOf(strip(it, unit, away), strip(it, unit, away * -1f)) }

        val visible = (0 until SAMPLES).filter { center(it) in 0f..length }.associateWith(::strips)
        if (visible.isEmpty()) return null
        val (first, second) = (0..1).map { side ->
            FloatArray(3) { channel ->
                visible.values.map { strips -> strips[side].map { it.channel(channel) }.sorted().middle() }.sorted().middle()
            }
        }
        val change = FloatArray(3) { second[it] - first[it] }
        val strength = max(1e-3f, sqrt(dot(change, change)))

        // Between strokes, the surface shows through. So at a border, the two sides have hardly any colour in common.
        fun differs(strips: List<IntArray>): Boolean {
            val (a, b) = strips.map { strip ->
                strip.map { (it.channel(0) * change[0] + it.channel(1) * change[1] + it.channel(2) * change[2]) / strength }.sorted()
            }
            return b[(b.size * MAX_SHARED).toInt()] - a[(a.size * (1 - MAX_SHARED)).toInt()] >= MIN_CHANGE
        }
        val seen = visible.mapValues { differs(it.value) }
        if (seen.count { it.value } < seen.size * MIN_BORDER) return null
        val counts = IntArray(SAMPLES + 1)
        for (i in 0 until SAMPLES) counts[i + 1] = counts[i] + if (seen[i] ?: differs(strips(i))) 1 else 0

        // A shadow only darkens the colour. Gray surfaces look like that too, so there it says nothing.
        val isShade = max(turn(first, GRAY), turn(second, GRAY)) > SAME_HUE && turn(first, second) < SAME_HUE
        return Border(line.from, unit, counts, start, step, if (isShade) SHADE_COST else 0f)
    }

    /** Pixels in a strip that starts a little [away] from a line and follows it. */
    private fun strip(at: Point, along: Point, away: Point) = IntArray(STRIP * ROWS) {
        val point = at + along * ((it % STRIP - STRIP / 2) * longest * STRIP_LENGTH / STRIP) + away * (0.6f + 0.4f * (it / STRIP))
        image.argb[point.y.toInt().coerceIn(0, size.height - 1) * size.width + point.x.toInt().coerceIn(0, size.width - 1)]
    }

    private fun Int.channel(index: Int) = (this shr 8 * index and 0xFF).toFloat()
    private fun List<Float>.middle() = this[size / 2]
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** Sine of the angle between two colours. It is 0 if one is only a darker shade of the other. */
    private fun turn(a: FloatArray, b: FloatArray) = sqrt(max(0f, 1 - dot(a, b) * dot(a, b) / max(1f, dot(a, a) * dot(b, b))))

    private companion object {
        val GRAY = floatArrayOf(1f, 1f, 1f)

        /** Places measured along each line. */
        const val SAMPLES = 96

        /** Distance of the strips from the line and their length, as shares of the longer image side. */
        const val AWAY = 0.006f
        const val STRIP_LENGTH = 0.03f

        /** Pixels measured along and across each strip. */
        const val STRIP = 15
        const val ROWS = 3

        /** Smallest difference between two surfaces (0 to 255), for all but this share of the pixels on each side. */
        const val MIN_CHANGE = 12f
        const val MAX_SHARED = 0.3f

        /** Smallest share of a side that must separate two surfaces. Something may be in the way. */
        const val MIN_BORDER = 0.6f

        /** Colours closer than this, about 5 degrees, can be the same one in light and shade. */
        const val SAME_HUE = 0.09f

        /** These make an area count as larger, so that one with clearer borders wins. */
        const val SHADE_COST = 9f
        const val GAP_COST = 2f
        const val IMAGE_BORDER_COST = 0.3f

        const val MAX_IMAGE_BORDERS = 2

        /** Focal length of a usual phone camera as a share of the longer image side. */
        const val FOCAL = 0.75f

        /** Smallest cosine between the image border and the side that replaces it, about 30 degrees. */
        const val MAX_TURN = 0.87f
        const val MAX_SIDES = 24

        /** Shortest side as a share of the shorter image side. */
        const val MIN_SHARE = 12
        const val MIN_GROWTH = 1.15f

        /** Differences up to this many pixels are ignored. */
        const val SAME = 8f
    }
}
