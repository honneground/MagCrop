package magcrop.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A boundary followed along its way through the image. It may lean and bend a little, like the side of a sheet in a photo.
 *
 * [axis] is the direction it roughly leads in. It was looked for along [span], which is divided into [positions].size
 * equal parts, and [positions] tells where it lies in the middle of each. It is visible in the parts that are [seen].
 */
internal class Boundary(val axis: Axis, val span: IntRange, val positions: FloatArray, val seen: BooleanArray, val score: Float) {
    private val part = (span.last - span.first + 1).toFloat() / positions.size
    val first = seen.indexOf(true)
    val last = seen.lastIndexOf(true)

    /** Share of the span along which it is visible. */
    val share: Float = seen.count { it }.toFloat() / seen.size

    /** The straight line that fits best: its position at the start of the span, and how much it moves for each pixel along. */
    val origin: Float
    val slope: Float

    /** Average distance between the boundary and that line. */
    val bend: Float

    init {
        val used = seen.indices.filter { seen[it] }
        var a = 0f
        var b = 0f
        var kept = used
        // Parts that are far off, such as next to a corner, must not turn the line.
        repeat(3) {
            val meanT = kept.sumOf { along(it).toDouble() } / kept.size
            val meanP = kept.sumOf { positions[it].toDouble() } / kept.size
            val square = kept.sumOf { (along(it) - meanT) * (along(it) - meanT) }
            b = if (square == 0.0) 0f else (kept.sumOf { (along(it) - meanT) * (positions[it] - meanP) } / square).toFloat()
            a = (meanP - b * meanT).toFloat()
            val off = used.map { abs(positions[it] - a - b * along(it)) }.sorted()
            val limit = max(1f, off[off.size / 2] * 2.5f)
            kept = used.filter { abs(positions[it] - a - b * along(it)) <= limit }.ifEmpty { used }
        }
        origin = a
        slope = b
        bend = used.map { abs(positions[it] - a - b * along(it)) }.average().toFloat()
    }

    /** Middle of a part, from the start of the span. */
    private fun along(index: Int) = (index + 0.5f) * part

    /** Middle of a part as an image coordinate. */
    fun at(index: Int): Float = span.first + along(index)

    /** Where the straight line lies at the image coordinate [along]. */
    fun lineAt(along: Float): Float = origin + slope * (along - span.first)

    /** How far it moves sideways between the ends of its visible part. */
    val lean: Float get() = abs(slope) * (last - first + 1) * part

    /**
     * How far it should have moved sideways where it stays in place for longest. A leaning boundary moves on all the time,
     * while upright lines next to each other make steps.
     */
    val stalled: Float get() {
        var longest = 0
        var from = first
        for (index in first..last) {
            if (abs(positions[index] - positions[from]) > 0.6f) from = index
            longest = max(longest, index - from)
        }
        return longest * part * abs(slope)
    }

    fun point(along: Float): Point = lineAt(along).let { if (axis == Axis.VERTICAL) Point(it, along) else Point(along, it) }
    val from: Point get() = point(span.first + first * part)
    val to: Point get() = point(span.first + (last + 1) * part)
}

/** Along its way, a boundary is looked at in this many parts. */
private const val PARTS = 64

/** The image is first reduced until the span has about this many pixels, so that curled paper looks straight. */
private const val ROUGH_LENGTH = 256

private const val ROUGH_DEPTH = 2048

/** Pixels between two tested slopes, at the end of the line. */
private const val TURN = 3

/** Neighbouring parts that are averaged. Texture cancels out, while a boundary may still change its colours further along. */
private const val WINDOW = 2

/** Colour changes count up to this value, so that a long boundary beats a few strong spots (0 to 255). */
private const val MOST_CHANGE = 24f

/** Average colour change that a boundary needs beyond the usual noise. */
private const val LEAST_CHANGE = 4f

/** Smallest rough score, and the most lines to look at closely. */
private const val LEAST_SCORE = 60f
private const val MOST_ROUGH = 300

/** Cost of a sideways step of one pixel between two parts, as a colour change. */
private const val STEP_COST = 5f
private const val MOST_STEP = 2

/** Share of the visible part that must really show a change that goes with its surroundings. */
private const val LEAST_SOLID = 0.92f

/** Smallest score of a boundary, and how far it may lie beside a straight line on average, in pixels. */
private const val LEAST_CLEAR = 0.2f
private const val MOST_BEND = 2f

/** Two boundaries closer than this many pixels are the same there. */
private const val TOUCHING = 2f

/**
 * Finds the boundaries that lead roughly along [axis] through [span], anywhere in the other direction. Clearest first.
 *
 * Compares colours and not only brightness, and what lies on either side may change along the way. A boundary leans by at
 * most [maxSlope] pixels per pixel.
 */
internal fun PixelImage.findBoundaries(axis: Axis, span: IntRange, maxSlope: Float): List<Boundary> {
    val rough = RoughImage(this, axis, span)
    if (rough.columns < PARTS / 2 || rough.rows < 8) return emptyList()
    val tracer = Tracer(this, axis, span)
    val traced = rough.lines(maxSlope).mapNotNull { tracer.trace(it.origin * rough.factor, it.slope, rough.factor * 1.5f + 2) }
    // Where two of them run together, both follow the same boundary for a while. The one that goes straight on is right.
    val result = ArrayList<Boundary>()
    for (next in traced.sortedByDescending { it.score }) if (result.none { it.sharesWayWith(next) || it.crosses(next) }) result += next
    return result
}

/** Whether one is first on one side of the other and then on its other side. Borders do not do that, but wrong guesses do. */
private fun Boundary.crosses(other: Boundary): Boolean {
    val gaps = positions.indices.filter { seen[it] && other.seen[it] }.map { positions[it] - other.positions[it] }
    return gaps.any { it > TOUCHING } && gaps.any { it < -TOUCHING }
}

private fun Boundary.sharesWayWith(other: Boundary): Boolean {
    val common = positions.indices.count { seen[it] && other.seen[it] && abs(positions[it] - other.positions[it]) <= TOUCHING }
    return common >= other.seen.count { it } * 0.4f
}

private class RoughLine(val origin: Float, val slope: Float, val score: Float)

/** The colours of the image, reduced and turned so that the span leads from left to right. */
private class RoughImage(image: PixelImage, axis: Axis, span: IntRange) {
    private val isFlat = axis == Axis.HORIZONTAL
    private val whole = if (isFlat) image.width else image.height
    private val depth = if (isFlat) image.height else image.width
    private val start = span.first.coerceIn(0, whole)
    private val covered = min(span.last + 1, whole) - start
    val factor = max(1, max((covered + ROUGH_LENGTH - 1) / ROUGH_LENGTH, (depth + ROUGH_DEPTH - 1) / ROUGH_DEPTH))
    val columns = covered / factor
    val rows = depth / factor

    /** Colour change from one row to the next in every part. Row y lies between pixels y-1 and y. */
    private val changes = FloatArray(PARTS * (rows + 1) * 3)

    init {
        if (columns >= PARTS / 2 && rows >= 8) {
            val profile = FloatArray((rows + 1) * 3)
            val step = max(1, factor / 3)
            for (part in 0 until PARTS) {
                // Only the middle of the part, or a leaning boundary would be blurred.
                val middle = start + ((part + 0.5f) * covered / PARTS).toInt()
                val half = max(factor, covered / PARTS / 3) / 2
                val from = max(start, middle - half)
                val to = min(start + covered - 1, middle + half)
                for (row in 0 until rows) {
                    var r = 0
                    var g = 0
                    var b = 0
                    var count = 0
                    for (across in row * factor until (row + 1) * factor step step) for (along in from..to step step) {
                        val pixel = image.argb[if (isFlat) across * image.width + along else along * image.width + across]
                        r += pixel shr 16 and 0xFF
                        g += pixel shr 8 and 0xFF
                        b += pixel and 0xFF
                        count++
                    }
                    profile[row * 3] = r.toFloat() / count
                    profile[row * 3 + 1] = g.toFloat() / count
                    profile[row * 3 + 2] = b.toFloat() / count
                }
                for (row in 1 until rows) for (c in 0..2) {
                    val before = max(0, row - 2)
                    val after = min(rows - 1, row + 1)
                    changes[(part * (rows + 1) + row) * 3 + c] =
                        ((profile[row * 3 + c] + profile[after * 3 + c] - profile[(row - 1) * 3 + c] - profile[before * 3 + c]) / 2).coerceIn(-MOST_CHANGE, MOST_CHANGE)
                }
            }
        }
    }

    private val r = FloatArray(PARTS + 1)
    private val g = FloatArray(PARTS + 1)
    private val b = FloatArray(PARTS + 1)
    private var first = 0
    private var last = 0

    /** Score of the best part of a line that lies at [middle] halfway, moving by [slope] rows for each part. */
    private fun measure(middle: Float, slope: Float): Float {
        var y = middle + 0.5f - slope * (PARTS - 1) / 2
        for (part in 0 until PARTS) {
            val row = y.toInt()
            val index = if (y >= 0 && row <= rows) (part * (rows + 1) + row) * 3 else 0
            r[part + 1] = r[part] + changes[index]
            g[part + 1] = g[part] + changes[index + 1]
            b[part + 1] = b[part] + changes[index + 2]
            y += slope
        }
        var best = 0f
        var sum = 0f
        var begin = 0
        for (part in 0 until PARTS) {
            val from = max(0, part - WINDOW)
            val to = min(PARTS, part + WINDOW + 1)
            sum += strongest(r[to] - r[from], g[to] - g[from], b[to] - b[from]) / (to - from) - LEAST_CHANGE
            if (sum <= 0) { sum = 0f; begin = part + 1 } else if (sum > best) { best = sum; first = begin; last = part }
        }
        return best
    }

    fun lines(maxSlope: Float): List<RoughLine> {
        val turns = max(1, (columns * maxSlope / TURN).toInt())
        fun slope(turn: Int) = (turn - turns) * TURN.toFloat() / PARTS
        val scores = FloatArray((2 * turns + 1) * (rows + 1)) { measure((it % (rows + 1)).toFloat(), slope(it / (rows + 1))) }
        val taken = Array(PARTS) { BooleanArray(rows + 1) }
        val found = ArrayList<RoughLine>()
        // Of equally good ones, the straightest is right.
        val order = compareByDescending<Int> { scores[it] }.thenBy { abs(it / (rows + 1) - turns) }
        for (index in scores.indices.filter { scores[it] >= LEAST_SCORE }.sortedWith(order)) {
            val middle = index % (rows + 1)
            val slope = slope(index / (rows + 1))
            val score = measure(middle.toFloat(), slope)
            fun row(part: Int) = (middle + 0.5f + slope * (part - (PARTS - 1) / 2f)).toInt().coerceIn(0, rows)
            // Most of it must be new.
            if ((first..last).count { taken[it][row(it)] } > (last - first + 1) / 2) continue
            for (part in first..last) for (y in max(0, row(part) - 1)..min(rows, row(part) + 1)) taken[part][y] = true
            val perPixel = slope * PARTS / columns
            found += RoughLine(middle - perPixel * columns / 2, perPixel, score)
            if (found.size == MOST_ROUGH) break
        }
        return found
    }
}

private fun strongest(r: Float, g: Float, b: Float) = max(abs(r), max(abs(g), abs(b)))

/** Follows lines through the pixels of the image itself. */
private class Tracer(private val image: PixelImage, private val axis: Axis, span: IntRange) {
    private val isFlat = axis == Axis.HORIZONTAL
    private val length = if (isFlat) image.width else image.height
    private val depth = if (isFlat) image.height else image.width
    private val start = span.first.coerceIn(0, length)
    private val covered = min(span.last + 1, length) - start
    private val part = covered.toFloat() / PARTS

    /** Follows the boundary near a line that lies at [origin] at the start of the span, and up to [reach] pixels beside it. */
    fun trace(origin: Float, slope: Float, reach: Float): Boundary? {
        val half = reach.roundToInt()
        val width = 2 * half + 1
        val colors = FloatArray(PARTS * (width + 3) * 3)
        val step = max(1f, part / 8)
        // Average of the whole pixels around which the colours of a part were taken.
        val centers = FloatArray(PARTS)
        for (index in 0 until PARTS) {
            var count = 0
            var along = index * part
            while (along < (index + 1) * part) {
                val at = min(length - 1, start + along.toInt())
                val center = (origin + slope * along).roundToInt()
                centers[index] += center.toFloat()
                for (k in 0 until width + 3) {
                    val across = (center - half - 2 + k).coerceIn(0, depth - 1)
                    val pixel = image.argb[if (isFlat) across * image.width + at else at * image.width + across]
                    val to = (index * (width + 3) + k) * 3
                    colors[to] += (pixel shr 16 and 0xFF).toFloat()
                    colors[to + 1] += (pixel shr 8 and 0xFF).toFloat()
                    colors[to + 2] += (pixel and 0xFF).toFloat()
                }
                count++
                along += step
            }
            centers[index] /= count.toFloat()
            for (k in 0 until (width + 3) * 3) colors[index * (width + 3) * 3 + k] /= count.toFloat()
        }
        // The change at offset k lies between its pixel and the one before.
        val changes = FloatArray(PARTS * width * 3)
        for (index in 0 until PARTS) for (k in 0 until width) for (c in 0..2) {
            fun color(at: Int) = colors[(index * (width + 3) + at) * 3 + c]
            changes[(index * width + k) * 3 + c] = (color(k + 2) + color(k + 3) - color(k + 1) - color(k)) / 2
        }
        // Together with the neighbouring parts, against noise.
        val strengths = FloatArray(PARTS * width)
        for (index in 0 until PARTS) for (k in 0 until width) {
            val at = (index * width + k) * 3
            val before = if (index > 0) at - width * 3 else at
            val after = if (index < PARTS - 1) at + width * 3 else at
            strengths[index * width + k] = strongest(
                changes[before] + changes[at] + changes[after],
                changes[before + 1] + changes[at + 1] + changes[after + 1],
                changes[before + 2] + changes[at + 2] + changes[after + 2],
            ) / 3
        }
        // The best way from one end to the other, where sideways steps cost something.
        val totals = FloatArray(PARTS * width)
        val steps = IntArray(PARTS * width)
        for (index in 0 until PARTS) for (k in 0 until width) {
            var best = if (index == 0) 0f else Float.NEGATIVE_INFINITY
            if (index > 0) for (d in -MOST_STEP..MOST_STEP) if (k + d in 0 until width) {
                val total = totals[(index - 1) * width + k + d] - STEP_COST * abs(d)
                if (total > best) { best = total; steps[index * width + k] = d }
            }
            totals[index * width + k] = best + min(strengths[index * width + k], 2 * MOST_CHANGE)
        }
        var k = (0 until width).maxBy { totals[(PARTS - 1) * width + it] }
        val way = IntArray(PARTS)
        for (index in PARTS - 1 downTo 0) { way[index] = k; k += steps[index * width + k] }
        val seen = BooleanArray(PARTS) { strengths[it * width + way[it]] >= LEAST_CHANGE + 1 }
        // Only the longest part without a large gap, or things on its extension would count too.
        keepLongest(seen)
        if (seen.count { it } < 6) return null
        val positions = FloatArray(PARTS) { centers[it] + peak(strengths, it * width, width, way[it]) - half }
        var sum = 0f
        for (index in 0 until PARTS) if (seen[index]) sum += min(strengths[index * width + way[index]], MOST_CHANGE)
        val range = seen.indexOf(true)..seen.lastIndexOf(true)
        // Lines of text and rows of things are only pieces, with gaps in between or changes that do not go together.
        var solid = 0
        for (index in range) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (i in max(0, index - 1)..min(PARTS - 1, index + 1)) {
                val at = (i * width + way[i]) * 3
                r += changes[at]
                g += changes[at + 1]
                b += changes[at + 2]
            }
            for (k in max(0, way[index] - 1)..min(width - 1, way[index] + 1)) {
                val at = (index * width + k) * 3
                if (strongest(changes[at], changes[at + 1], changes[at + 2]) >= LEAST_CHANGE && changes[at] * r + changes[at + 1] * g + changes[at + 2] * b > 0) {
                    solid++
                    break
                }
            }
        }
        if (solid < range.count() * LEAST_SOLID) return null
        val plain = Boundary(axis, start until start + covered, positions, seen, 0f)
        return Boundary(axis, start until start + covered, positions, seen, sum / PARTS / MOST_CHANGE / (1 + plain.bend / 2)).takeIf { it.score >= LEAST_CLEAR && it.bend <= MOST_BEND }
    }

    /** Where the change is strongest next to [k], also between two pixels. Leaning boundaries move by small steps. */
    private fun peak(strengths: FloatArray, row: Int, width: Int, k: Int): Float {
        val top = (max(0, k - 1)..min(width - 1, k + 1)).maxBy { strengths[row + it] }
        if (top == 0 || top == width - 1) return top.toFloat()
        val before = strengths[row + top - 1]
        val after = strengths[row + top + 1]
        val curve = 2 * strengths[row + top] - before - after
        return if (curve <= 0) top.toFloat() else top + ((after - before) / 2 / curve).coerceIn(-0.5f, 0.5f)
    }

    private fun keepLongest(seen: BooleanArray) {
        var best = 0 until 0
        var from = -1
        var last = -1
        for (index in 0..seen.size) {
            val ends = index == seen.size || from >= 0 && !seen[index] && index - last > PARTS / 8
            if (ends && from >= 0) {
                if (last - from > best.last - best.first) best = from..last
                from = -1
            }
            if (index < seen.size && seen[index]) { if (from < 0) from = index; last = index }
        }
        for (index in seen.indices) if (index !in best) seen[index] = false
    }
}
