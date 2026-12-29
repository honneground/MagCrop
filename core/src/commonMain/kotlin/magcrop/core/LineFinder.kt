package magcrop.core

import kotlin.math.max
import kotlin.math.min

/** A straight boundary in the image, at any angle. It is visible between [from] and [to]. */
internal class ImageLine(val from: Point, val to: Point, val score: Float, private val image: PixelImage?, private val tolerance: Float) {
    /** Measured in the full image. Only lines that are used need this. */
    val exact: ImageLine by lazy {
        val found = image?.findLine(from, to, tolerance, tolerance) ?: return@lazy this
        ImageLine(found.from, found.to, score, null, 0f)
    }
}

/** The image is reduced to about this size first. That is faster and averages out noise. */
private const val WORK_SIZE = 640
private const val COLUMNS = 48

/** Lines may lean up to this slope from horizontal or vertical, which is 35 degrees. */
private const val MAX_SLOPE = 0.7f

/** Pixels between two tested slopes, at the end of the line. */
private const val SLOPE_STEP = 3

/** Brightness changes count up to this value, so a long line beats a few strong spots (0 to 255). */
private const val MAX_CHANGE = 24f

/** A line continues while its brightness changes by more than this on average. */
private const val NOISE = 3.5f

/** Smallest sum of changes beyond the noise. A short line must be clear, a faint one long. */
private const val MIN_SCORE = 70f

/** Smallest share of a line that must show the change. */
private const val MIN_SUPPORT = 0.8f

/** A boundary is up to this many pixels wide to each side in the reduced image. */
private const val THICKNESS = 3
private const val MAX_LINES = 60

/** Next to a crop, faint borders matter too, and must not lose their place to all the clear lines in a photo. */
private const val MAX_LINES_IN_PART = 400

/** A part of the image is reduced to about this many pixels along its lines, so that curled paper still looks straight, and to this many across them. */
private const val PART_SIZE = 160
private const val PART_DEPTH = 2048

/** Finds the straight boundaries of the whole image, clearest first. */
internal fun PixelImage.findLines(): List<ImageLine> {
    val factor = max(1, (max(width, height) + WORK_SIZE - 1) / WORK_SIZE)
    val columns = width / factor
    val rows = height / factor
    if (columns < COLUMNS || rows < COLUMNS) return emptyList()
    val gray = reduced(factor, 0, 0, columns, rows)
    val turned = FloatArray(gray.size) { gray[it % rows * columns + it / rows] }
    val tolerance = 2f * factor
    fun scaled(across: Float, along: Float) = Point(across * factor, along * factor)
    val flat = flatLines(gray, columns, rows).map { ImageLine(scaled(it.x1, it.y1), scaled(it.x2, it.y2), it.score, this, tolerance) }
    val steep = flatLines(turned, rows, columns).map { ImageLine(scaled(it.y1, it.x1), scaled(it.y2, it.x2), it.score, this, tolerance) }
    return (flat + steep).sortedByDescending { it.score }
}

/**
 * Finds the boundaries that cross the image near [axis], looking only at [span] in that direction. Clearest first.
 *
 * So a border that is short or faint compared with the image is found once the crop is about as wide as it.
 */
internal fun PixelImage.findLines(axis: Axis, span: IntRange): List<ImageLine> {
    val isFlat = axis == Axis.HORIZONTAL
    val length = if (isFlat) width else height
    val depth = if (isFlat) height else width
    val start = span.first.coerceIn(0, length)
    val covered = min(span.last + 1, length) - start
    val factor = max(1, max((covered + PART_SIZE - 1) / PART_SIZE, (depth + PART_DEPTH - 1) / PART_DEPTH))
    val columns = covered / factor
    val rows = depth / factor
    if (columns < COLUMNS || rows < COLUMNS) return emptyList()
    val gray = if (isFlat) reduced(factor, start, 0, columns, rows) else {
        val upright = reduced(factor, 0, start, rows, columns)
        FloatArray(upright.size) { upright[it % columns * rows + it / columns] }
    }
    fun scaled(along: Float, across: Float) =
        if (isFlat) Point(start + along * factor, across * factor) else Point(across * factor, start + along * factor)
    return flatLines(gray, columns, rows, MAX_LINES_IN_PART).map { ImageLine(scaled(it.x1, it.y1), scaled(it.x2, it.y2), it.score, this, 2f * factor) }
}

/** Average brightness of blocks of [factor] pixels, starting at [originX] and [originY]. */
private fun PixelImage.reduced(factor: Int, originX: Int, originY: Int, columns: Int, rows: Int): FloatArray {
    // Large blocks do not need every pixel.
    val step = max(1, factor / 4)
    return FloatArray(columns * rows) { index ->
        val left = originX + index % columns * factor
        val top = originY + index / columns * factor
        var sum = 0
        var count = 0
        for (y in top until top + factor step step) for (x in left until left + factor step step) {
            val pixel = argb[y * width + x]
            sum += (pixel shr 16 and 0xFF) * 77 + (pixel shr 8 and 0xFF) * 150 + (pixel and 0xFF) * 29
            count++
        }
        sum / (count * 256f)
    }
}

private class Segment(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val score: Float)

/** Brightness changes from one row to the next in some columns of the image. Row y lies between pixels y-1 and y. */
private class Changes(gray: FloatArray, private val width: Int, val height: Int) {
    private val values = FloatArray(COLUMNS * (height + 1))

    init {
        // Averaged along the row against noise.
        val half = max(1, width / COLUMNS / 3)
        val profile = FloatArray(height)
        for (i in 0 until COLUMNS) {
            val x = ((i + 0.5f) * width / COLUMNS).toInt()
            for (y in 0 until height) {
                var sum = 0f
                for (column in x - half..x + half) sum += gray[y * width + column.coerceIn(0, width - 1)]
                profile[y] = sum / (2 * half + 1)
            }
            for (y in 2..height - 2) {
                values[i * (height + 1) + y] = ((profile[y] + profile[y + 1] - profile[y - 1] - profile[y - 2]) / 2).coerceIn(-MAX_CHANGE, MAX_CHANGE)
            }
        }
    }

    // The best part of the line measured last.
    var score = 0f
        private set
    private var first = 0
    private var last = 0
    private var sign = 1

    /** Finds the part of a line that follows a boundary best. All its changes go in the same direction, unlike in text and texture. */
    fun measure(middle: Int, slope: Float) {
        var up = 0f
        var down = 0f
        var upStart = 0
        var downStart = 0
        score = 0f
        var y = start(middle, slope)
        for (i in 0 until COLUMNS) {
            val row = y.toInt()
            val change = if (y >= 0 && row <= height) values[i * (height + 1) + row] else 0f
            y += slope
            up += change - NOISE
            down += -change - NOISE
            if (up <= 0) { up = 0f; upStart = i + 1 } else if (up > score) { score = up; first = upStart; last = i; sign = 1 }
            if (down <= 0) { down = 0f; downStart = i + 1 } else if (down > score) { score = down; first = downStart; last = i; sign = -1 }
        }
    }

    /** Share of the part measured last that really shows the change. */
    fun support(middle: Int, slope: Float): Float {
        var count = 0
        for (i in first..last) if (values[i * (height + 1) + row(middle, slope, i)] * sign > NOISE) count++
        return count.toFloat() / (last - first + 1)
    }

    /** Takes the part measured last out, so its pixels do not count for another line as well. */
    fun take(middle: Int, slope: Float): Segment {
        for (i in first..last) {
            val row = row(middle, slope, i)
            for (y in max(0, row - THICKNESS)..min(height, row + THICKNESS)) {
                val index = i * (height + 1) + y
                if (values[index] * sign > 0) values[index] = 0f
            }
        }
        val size = width.toFloat() / COLUMNS
        fun at(column: Int) = middle + slope * (column - COLUMNS / 2f)
        return Segment(first * size, at(first), (last + 1) * size, at(last + 1), score)
    }

    private fun start(middle: Int, slope: Float) = middle + 0.5f - slope * (COLUMNS - 1) / 2
    private fun row(middle: Int, slope: Float, column: Int) = (start(middle, slope) + slope * column).toInt().coerceIn(0, height)
}

/** Finds the lines that lead from left to right, clearest first. They may cover only a part of the way. */
private fun flatLines(gray: FloatArray, width: Int, height: Int, limit: Int = MAX_LINES): List<Segment> {
    val changes = Changes(gray, width, height)
    val turns = (width * MAX_SLOPE / SLOPE_STEP).toInt()
    fun slope(turn: Int) = (turn - turns) * SLOPE_STEP.toFloat() / COLUMNS
    val scores = FloatArray((2 * turns + 1) * (height + 1)) { index ->
        changes.measure(index % (height + 1), slope(index / (height + 1)))
        changes.score
    }
    val found = ArrayList<Segment>()
    for (index in scores.indices.filter { scores[it] >= MIN_SCORE }.sortedByDescending { scores[it] }) {
        val middle = index % (height + 1)
        val slope = slope(index / (height + 1))
        changes.measure(middle, slope)
        if (changes.score < MIN_SCORE || changes.support(middle, slope) < MIN_SUPPORT) continue
        found += changes.take(middle, slope)
        if (found.size == limit) break
    }
    return found
}
