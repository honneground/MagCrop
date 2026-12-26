package magcrop.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the pictures on a plain background, such as photos in a chat or a list.
 *
 * A single line inside a photo can look exactly like its border. What sets the border apart is that the background
 * beside it stays plain along its whole length, and that three more sides like that close the rectangle.
 * So a side may even fade into the background in places.
 */
internal fun PixelImage.findPictures(compressed: Boolean): List<CropRect> {
    val vertical = SideScan(this, Axis.VERTICAL, compressed)
    val horizontal = SideScan(this, Axis.HORIZONTAL, compressed)
    val lefts = vertical.sides(before = true)
    val rights = vertical.sides(before = false)
    val tops = horizontal.sides(before = true)
    val bottoms = horizontal.sides(before = false)

    val found = ArrayList<Pair<CropRect, Float>>()
    val shortest = max(MIN_PICTURE, (min(width, height) * MIN_SIZE).toInt())
    for (left in lefts) for (right in rights) {
        if (right.position - left.position < shortest) continue
        val above = tops.filter { it.share(left.position, right.position) >= MIN_SHARE }
        if (above.isEmpty()) continue
        val below = bottoms.filter { it.share(left.position, right.position) >= MIN_SHARE }
        for (top in above) for (bottom in below) {
            if (bottom.position - top.position < shortest || isStrip(right.position - left.position, bottom.position - top.position)) continue
            if (left.isBorder && right.isBorder && top.isBorder && bottom.isBorder) continue
            val a = left.share(top.position, bottom.position)
            if (a < MIN_SHARE) continue
            val b = right.share(top.position, bottom.position)
            if (b < MIN_SHARE) continue
            val sum = a + b + top.share(left.position, right.position) + bottom.share(left.position, right.position)
            if (sum < MIN_SUM) continue
            val clear = left.clarity(top.position, bottom.position) + right.clarity(top.position, bottom.position) +
                top.clarity(left.position, right.position) + bottom.clarity(left.position, right.position)
            found += CropRect(left.position, top.position, right.position, bottom.position) to
                sum + clear * CLARITY - difference(listOf(left.background(top.position, bottom.position), right.background(top.position, bottom.position), top.background(left.position, right.position), bottom.background(left.position, right.position)))
        }
    }

    // Parts of a picture and groups of several also look like one, but with less of their sides standing out.
    val pictures = ArrayList<CropRect>()
    for ((rect, _) in found.sortedWith(compareBy({ -it.second }, { -it.first.area }))) {
        if (pictures.none { it.shared(rect) > MOST_SHARED * min(it.area, rect.area) } && isPicture(rect) && !isGroup(rect, compressed)) pictures += rect
    }
    return pictures
}

/**
 * How much the backgrounds beside the sides differ, up to [MISMATCH].
 *
 * Beside a line inside a picture lies another part of the picture, but around the picture it is all the same.
 */
private fun difference(sides: List<FloatArray?>): Float {
    val known = sides.filterNotNull()
    var most = 0f
    for (a in known) for (b in known) for (i in a.indices) most = max(most, abs(a[i] - b[i]))
    return MISMATCH * most / (most + SOFT)
}

internal val CropRect.area: Double get() = (right - left).toDouble() * (bottom - top)

private fun CropRect.shared(other: CropRect): Double =
    max(0, min(right, other.right) - max(left, other.left)).toDouble() * max(0, min(bottom, other.bottom) - max(top, other.top))

/** Lists, cards and text have a background of one colour. Photos do not. */
private fun PixelImage.isPicture(rect: CropRect): Boolean {
    val columns = min(SAMPLES, rect.right - rect.left)
    val rows = min(SAMPLES, rect.bottom - rect.top)
    val colors = IntArray(columns * rows) {
        val x = rect.left + (rect.right - rect.left) * (it % columns) / columns
        val y = rect.top + (rect.bottom - rect.top) * (it / columns) / rows
        argb[y * width + x] shr 2 and 0x3F3F3F
    }
    colors.sort()
    val counts = ArrayList<Int>()
    var start = 0
    for (i in 1..colors.size) if (i == colors.size || colors[i] != colors[start]) {
        counts += i - start
        start = i
    }
    return counts.sortedDescending().take(4).sum() < colors.size * MAX_PLAIN
}

private fun isStrip(width: Int, height: Int) = max(width, height) > min(width, height) * MAX_ASPECT

/** Whether the background runs through [rect], as it does between cards, buttons or several pictures. */
private fun PixelImage.isGroup(rect: CropRect, compressed: Boolean): Boolean {
    val tolerance = if (compressed) 8 else 2
    val columns = rect.right - rect.left
    val rows = rect.bottom - rect.top
    // The colour just outside, from a side that is not at the image border.
    val beside = when {
        rect.left >= 4 -> argb[(rect.top + rows / 2) * width + rect.left - 4]
        rect.right <= width - 4 -> argb[(rect.top + rows / 2) * width + rect.right + 3]
        rect.top >= 4 -> argb[(rect.top - 4) * width + rect.left + columns / 2]
        else -> argb[(rect.bottom + 3) * width + rect.left + columns / 2]
    }
    fun isGap(along: Int, across: Int, colorAt: (Int, Int) -> Int): Boolean {
        var plain = 0
        for (at in along / INNER until along - along / INNER) {
            plain = if ((0 until across step 4).all { isClose(colorAt(at, it), beside, tolerance) }) plain + 1 else 0
            if (plain >= MIN_GAP) return true
        }
        return false
    }
    return isGap(rows, columns) { y, x -> argb[(rect.top + y) * width + rect.left + x] } ||
        isGap(columns, rows) { x, y -> argb[(rect.top + y) * width + rect.left + x] }
}

private fun isClose(a: Int, b: Int, tolerance: Int) = (0..16 step 8).all { abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= tolerance }

/**
 * One possible side of a picture. All arrays are sums over the blocks along it, up to each index:
 * how many stand out, how many have a plain background or stand out, how clearly they do, and the background's colour.
 */
internal class Side(val position: Int, private val hits: IntArray, private val plain: IntArray, private val clear: FloatArray, private val colors: Array<FloatArray>, private val blockSize: Int, val isBorder: Boolean) {

    /** How much of the side between [from] and [to] stands out, or 0 if the background beside it is not plain. */
    fun share(from: Int, to: Int): Float = part(from, to) { first, last ->
        val share = (hits[last] - hits[first]).toFloat() / (last - first)
        when {
            isBorder -> BORDER_SHARE + (1 - BORDER_SHARE) * share
            plain[last] - plain[first] < (last - first) * MIN_PLAIN -> 0f
            else -> share
        }
    }

    fun clarity(from: Int, to: Int): Float = part(from, to) { first, last -> (clear[last] - clear[first]) / (last - first) }

    /** Average colour beside the side, or null at the image border. */
    fun background(from: Int, to: Int): FloatArray? =
        if (isBorder) null else FloatArray(3) { i -> part(from, to) { first, last -> (colors[i][last] - colors[i][first]) / (last - first) } }

    private inline fun part(from: Int, to: Int, measure: (Int, Int) -> Float): Float {
        // Rounded corners bend away from the line.
        val corner = min(MAX_ROUND, (to - from) / 5)
        val first = (from + corner) / blockSize
        val last = min(hits.size - 1, max(first + 1, (to - corner) / blockSize))
        return if (last <= first) 0f else measure(first, last)
    }
}

/** Looks along one axis for places where a plain background ends. */
internal class SideScan(private val image: PixelImage, private val axis: Axis, compressed: Boolean) {
    private val length = if (axis == Axis.VERTICAL) image.width else image.height
    private val blockSize = if (image.width * image.height >= LARGE) LARGE_BLOCK else BLOCK
    private val blocks = (if (axis == Axis.VERTICAL) image.height else image.width) / blockSize
    private val calm = if (compressed) 5 else 2

    /** Smallest change of an averaged colour (0 to 255) that ends the background. */
    private val leastStep = if (compressed) 6 else 3

    /** For every block and position: whether the background ends here, and whether it is plain just before. */
    private val marks = arrayOf(ByteArray(blocks * length), ByteArray(blocks * length))

    /** Whether content reaches the start or the end of each block. */
    private val busy = Array(2) { BooleanArray(blocks) }

    init {
        val colors = IntArray(length * 3)
        val spread = IntArray(length)
        for (block in 0 until blocks) {
            average(block, colors, spread)
            busy[0][block] = (0 until EDGE).any { spread[it] > calm }
            busy[1][block] = (length - EDGE until length).any { spread[it] > calm }
            mark(block, colors, spread, marks[0], 1)
            mark(block, colors, spread, marks[1], -1)
        }
    }

    /** Adds up some pixels of the [block] at every position. [spread] is how much they differ. */
    private fun average(block: Int, colors: IntArray, spread: IntArray) {
        val pixels = image.argb
        val step = if (axis == Axis.VERTICAL) 1 else image.width
        val stride = (if (axis == Axis.VERTICAL) image.width else 1) * (blockSize / SAMPLES_PER_BLOCK)
        var start = block * blockSize * (if (axis == Axis.VERTICAL) image.width else 1)
        for (at in 0 until length) {
            var index = start
            var r = 0
            var g = 0
            var b = 0
            var low = 255
            var high = 0
            for (i in 0 until SAMPLES_PER_BLOCK) {
                val pixel = pixels[index]
                val middle = pixel shr 8 and 0xFF
                r += pixel shr 16 and 0xFF
                g += middle
                b += pixel and 0xFF
                if (middle < low) low = middle
                if (middle > high) high = middle
                index += stride
            }
            colors[3 * at] = r
            colors[3 * at + 1] = g
            colors[3 * at + 2] = b
            spread[at] = high - low
            start += step
        }
    }

    private fun change(colors: IntArray, a: Int, b: Int): Int {
        val red = abs(colors[3 * a] - colors[3 * b])
        val green = abs(colors[3 * a + 1] - colors[3 * b + 1])
        val blue = abs(colors[3 * a + 2] - colors[3 * b + 2])
        return if (red > green) (if (red > blue) red else blue) else if (green > blue) green else blue
    }

    private fun mark(block: Int, colors: IntArray, spread: IntArray, target: ByteArray, direction: Int) {
        val base = block * length
        // Colours are sums of this many pixels.
        val scale = SAMPLES_PER_BLOCK
        // No change is large enough to excuse more unrest than this.
        val most = (255 * scale * RIPPLE).toInt()
        for (i in MARGIN until length - 2) {
            // Seen from the other end for right and bottom sides.
            val at = if (direction > 0) i else length - 1 - i
            val near = at - 2 * direction
            val reference = at - 3 * direction
            val far = at - 4 * direction
            var unrest = max(spread[near], max(spread[reference], spread[far])) * scale
            if (unrest > most) continue
            unrest = max(unrest, max(change(colors, near, reference), change(colors, far, reference)))
            if (unrest > most) continue
            val here = max(change(colors, at, reference), spread[at] * scale - unrest)
            val next = max(here, max(change(colors, at + direction, reference), change(colors, at + 2 * direction, reference)))
            if (unrest > calm * scale && unrest > next * RIPPLE) continue
            var value = PLAIN
            if (here >= leastStep * scale && here >= next * HALF) {
                val before = max(change(colors, at - direction, reference), spread[at - direction] * scale - unrest)
                val contrast = here.toFloat() / scale
                if (before < next * HALF) value = (HIT + 100 * contrast / (contrast + SOFT)).toInt()
            }
            target[base + if (direction > 0) at else at + 1] = value.toByte()
        }
    }

    /** All positions with a long enough part that stands out. [before] is true for left and top sides. */
    fun sides(before: Boolean): List<Side> {
        val marks = marks[if (before) 0 else 1]
        val longest = IntArray(length)
        val total = IntArray(length)
        for (position in 1 until length - 1) {
            var run = 0
            var gap = 0
            for (block in 0 until blocks) {
                val index = block * length + position
                val hit = max(marks[index].toInt(), max(marks[index - 1].toInt(), marks[index + 1].toInt())) >= HIT
                if (marks[index] >= HIT) total[position]++
                if (hit) {
                    run++
                    gap = 0
                    longest[position] = max(longest[position], run)
                } else if (++gap > MAX_GAP) run = 0
            }
        }
        val found = (1 until length - 1).filter { position ->
            longest[position] >= MIN_PICTURE / blockSize && (max(1, position - 2)..min(length - 2, position + 2)).all {
                total[it] < total[position] || total[it] == total[position] && it >= position
            }
        }
        // Photos of a whole scene have hundreds, and comparing all of them would take long.
        val result = found.sortedByDescending { total[it] }.take(MOST_SIDES).mapTo(ArrayList()) { position ->
            side(position, if (before) position - 3 else position + 2) { block ->
                val index = block * length + position
                max(marks[index].toInt(), max(marks[index - 1].toInt(), marks[index + 1].toInt()))
            }
        }
        // Pictures often reach the image border. There, content that is not plain takes the place of a visible side.
        result += side(if (before) 0 else length, null) { if (busy[if (before) 0 else 1][it]) HIT + 50 else PLAIN }
        return result
    }

    private inline fun side(position: Int, beside: Int?, mark: (Int) -> Int): Side {
        val hits = IntArray(blocks + 1)
        val plain = IntArray(blocks + 1)
        val clear = FloatArray(blocks + 1)
        for (block in 0 until blocks) {
            val value = mark(block)
            hits[block + 1] = hits[block] + if (value >= HIT) 1 else 0
            plain[block + 1] = plain[block] + if (value >= PLAIN) 1 else 0
            clear[block + 1] = clear[block] + if (value >= HIT) (value - HIT) / 100f else 0f
        }
        val step = if (axis == Axis.VERTICAL) 1 else image.width
        val stride = if (axis == Axis.VERTICAL) image.width else 1
        val colors = Array(3) { i ->
            val sums = FloatArray(blocks + 1)
            if (beside != null) for (block in 0 until blocks) {
                sums[block + 1] = sums[block] + (image.argb[beside * step + (block * blockSize + blockSize / 2) * stride] shr 8 * i and 0xFF)
            }
            sums
        }
        return Side(position, hits, plain, clear, colors, blockSize, beside == null)
    }
}

/** Pixels along a side that are looked at together, how many of them, and from how many pixels on images count as large. */
private const val BLOCK = 8
private const val LARGE_BLOCK = 16
private const val SAMPLES_PER_BLOCK = 4
private const val LARGE = 6_000_000
private const val HIT = 2
private const val PLAIN = 1

/** Smallest side of a picture, in pixels. */
private const val MIN_PICTURE = 64

/** Smallest side as a share of the shorter image side, which leaves out icons. */
private const val MIN_SIZE = 0.09f

/** Pictures are not longer than this many times their width, and gaps between them not thinner than some pixels. */
private const val MAX_ASPECT = 6
private const val MIN_GAP = 4

/** Dark rims are common, so gaps do not count within this fraction of the size from the sides. */
private const val INNER = 12

/** The background is compared this many pixels away from the side. */
private const val MARGIN = 4

/** Compression leaves ripples of up to this share of the change beside it. */
private const val RIPPLE = 0.25f
private const val HALF = 0.4f

/** Contrast that counts as half clear, and how much clear sides are preferred. */
private const val SOFT = 12f
private const val CLARITY = 0.25f

/** Penalty for different backgrounds beside the sides. */
private const val MISMATCH = 1f

/** Blocks without a visible change that may interrupt a side. */
private const val MAX_GAP = 3

private const val MOST_SIDES = 150

/** Share of each side that must stand out, and the sum for all four. */
private const val MIN_SHARE = 0.3f
private const val MIN_SUM = 2.3f

/** What the image border counts, where a picture may end without any background. */
private const val BORDER_SHARE = 0.5f
private const val EDGE = 4

/** Share of each side with a plain background. The rest may be text or icons touching it. */
private const val MIN_PLAIN = 0.85f
private const val MAX_ROUND = 60

/** Pictures cannot overlap by more than this share of the smaller one. */
private const val MOST_SHARED = 0.1
private const val SAMPLES = 48

/** If the most frequent colours cover less than this, the content is a picture. */
private const val MAX_PLAIN = 0.4f
