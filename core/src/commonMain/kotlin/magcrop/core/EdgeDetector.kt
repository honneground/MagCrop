package magcrop.core

import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A position to snap to.
 *
 * [position] is the boundary between pixels: p lies between pixels p-1 and p,
 * so it can be used directly as a crop coordinate. 0 and the image length are both valid.
 * [score] ranges from 0 to 1. Higher means a clearer, more continuous boundary.
 */
public data class SnapCandidate(val position: Int, val score: Float)

/** Where an edge should snap to. [pull] is the strength of the boundary, up to 1, and scales its reach. */
public data class SnapTarget(val position: Int, val pull: Float)

/**
 * Finds horizontal and vertical boundaries in screenshots.
 *
 * Only pixels in the queried range are measured. Nothing is precomputed, so long screenshots need no extra memory.
 * Recent measurements are cached, so an instance must not be used by several threads at once.
 */
public class EdgeDetector(internal val image: PixelImage) {

    /** Whether the image had lossy compression. If so, weak boundaries beside strong ones are mostly ripples. */
    internal val compressed: Boolean = looksCompressed(image)

    /** Pictures on a plain background. Takes a moment the first time, see [preparePictures]. */
    internal val pictures: List<CropRect> by lazy { image.findPictures(compressed).map(::clearest) }

    /** Pictures whose content cannot be anything else. Larger ones may be a background with cards on it. */
    internal val surePictures: List<CropRect> by lazy {
        pictures.filter { it.area < image.width.toDouble() * image.height * MOST_OF_SCREEN }
    }

    /** Looks for pictures in advance, so that the first drag does not have to wait. */
    public fun preparePictures() {
        surePictures
    }

    /** Straight boundaries at any angle. Takes a moment the first time, see [prepareLines]. */
    internal val lines: List<ImageLine> by lazy { image.findLines() }

    /** Looks in advance for the leaning boundaries that dragging [side] of [crop] needs, so that the drag does not have to wait. Can run on another thread. */
    public fun prepareLines(crop: CropShape, side: Int) {
        when (crop) {
            // The sides of a free crop start at the top.
            is CropRect -> CropEdge.entries[(side + 1) % 4].let { boundaries(it.axis, crop.spanAlong(it), UPRIGHT) }
            is CropQuad -> {
                lines
                boundariesAlong(crop, side)
            }
        }
    }

    private class Search(val axis: Axis, val span: IntRange, val maxSlope: Float, val found: List<Boundary>)

    // One for each side, and some more for corners. Threads may replace each other's lists, which only costs time.
    @Volatile
    private var searches: List<Search> = emptyList()

    /**
     * Boundaries that lead roughly along [axis] through [span], see [findBoundaries].
     *
     * While a corner moves, the span changes all the time. If it need not be [exact], a search for almost the same span is good enough.
     */
    internal fun boundaries(axis: Axis, span: IntRange, maxSlope: Float, exact: Boolean = true): List<Boundary> {
        val recent = searches
        fun Search.fits(): Boolean {
            val common = min(span.last, this.span.last) - max(span.first, this.span.first) + 1
            val whole = max(span.last, this.span.last) - min(span.first, this.span.first) + 1
            return axis == this.axis && maxSlope == this.maxSlope && common >= whole * ALMOST_SAME
        }
        recent.firstOrNull { it.axis == axis && it.span == span && it.maxSlope == maxSlope }?.let { return it.found }
        if (!exact) recent.firstOrNull { it.fits() }?.let { return it.found }
        return image.findBoundaries(axis, span, maxSlope).also { searches = (listOf(Search(axis, span, maxSlope, it)) + recent).take(8) }
    }

    /** Boundaries at any angle that lead roughly along [side] of [crop], found in the part of the image that this side spans. */
    internal fun boundariesAlong(crop: CropQuad, side: Int): List<Boundary> {
        val from = crop.corners[side]
        val to = crop.corners[(side + 1) % 4]
        val axis = if (abs(to.x - from.x) > abs(to.y - from.y)) Axis.HORIZONTAL else Axis.VERTICAL
        val ends = if (axis == Axis.HORIZONTAL) listOf(from.x, to.x) else listOf(from.y, to.y)
        val length = crossLength(axis)
        return boundaries(axis, floor(ends.min()).toInt().coerceIn(0, length) until ceil(ends.max()).toInt().coerceIn(0, length), SLANTED)
    }

    /**
     * Returns the boundaries within [range] in ascending order.
     *
     * [span] is the range the crop rectangle covers in the other direction. Only that part is measured.
     */
    public fun candidates(axis: Axis, range: IntRange, span: IntRange): List<SnapCandidate> {
        val length = if (axis == Axis.VERTICAL) image.width else image.height
        val crossLength = if (axis == Axis.VERTICAL) image.height else image.width
        val spanStart = max(span.first, 0)
        val spanEnd = min(span.last + 1, crossLength)
        val first = max(range.first, 0)
        val last = min(range.last, length)
        if (first > last || spanStart >= spanEnd) return emptyList()

        val scan = scanFor(axis, spanStart, spanEnd, length)
        val result = ArrayList<SnapCandidate>()
        if (first == 0) result += SnapCandidate(0, 1f)
        for (position in max(first, 1)..min(last, length - 1)) scan.candidate(position)?.let(result::add)
        if (last == length) result += SnapCandidate(length, 1f)
        return result
    }

    /** Moves each side by up to [REFINE] pixels to where the boundary is clearest along its whole length. */
    internal fun clearest(rect: CropRect): CropRect = CropEdge.entries.fold(rect) { result, edge ->
        val position = result[edge]
        if (position == 0 || position == if (edge.axis == Axis.VERTICAL) image.width else image.height) return@fold result
        candidates(edge.axis, position - REFINE..position + REFINE, result.spanAlong(edge))
            .maxWithOrNull(compareBy({ it.score }, { -abs(it.position - position) }))
            ?.let { result.moved(edge, it.position, ImageSize(image.width, image.height)) } ?: result
    }

    /** Length of the lines along [axis]. */
    internal fun crossLength(axis: Axis): Int = if (axis == Axis.VERTICAL) image.height else image.width

    private val scans = arrayOfNulls<Scan>(Axis.entries.size)

    /** The span stays the same while one edge is dragged, so keep the latest scan for each axis. */
    private fun scanFor(axis: Axis, spanStart: Int, spanEnd: Int, length: Int): Scan {
        val recent = scans[axis.ordinal]
        if (recent != null && recent.spanStart == spanStart && recent.spanEnd == spanEnd) return recent
        return Scan(axis, spanStart, spanEnd, length).also { scans[axis.ordinal] = it }
    }

    /** Measures boundary lines on demand and remembers them for a fixed axis and span. */
    private inner class Scan(val axis: Axis, val spanStart: Int, val spanEnd: Int, val length: Int) {
        private val lines = arrayOfNulls<Line>(length + 1)
        private val steps = FloatArray(length + 1) { -1f }

        fun line(position: Int): Line =
            lines[position] ?: measure(axis, position, spanStart, spanEnd).also { lines[position] = it }

        /** Blur spreads one colour step over several pixels. Adds neighbours of the same direction to restore the full step. */
        fun step(position: Int): Float {
            if (steps[position] < 0f) {
                val line = line(position)
                var sum = line.strength
                if (sum > 0f) for (q in intArrayOf(position - 1, position + 1)) {
                    if (q !in 1 until length) continue
                    val strength = line(q).strength
                    if (strength > 0f && sameDirection(axis, position, q, spanStart, spanEnd)) sum += strength
                }
                steps[position] = sum
            }
            return steps[position]
        }

        fun candidate(position: Int): SnapCandidate? {
            val line = line(position)
            val spanLength = spanEnd - spanStart
            if (line.score * spanLength < min(MIN_WEIGHT, spanLength * 0.25f) || !isPeak(position)) return null
            return SnapCandidate(position, line.score)
        }

        private fun isPeak(p: Int): Boolean {
            val line = line(p)
            // In lossless images a real boundary is flat on at least one side, while shadows change on both.
            val clean by lazy(LazyThreadSafetyMode.NONE) {
                !compressed && (isFlat(axis, p, p - 1, spanStart, spanEnd) || isFlat(axis, p, p + 1, spanStart, spanEnd))
            }
            for (q in max(1, p - NEIGHBOURHOOD)..min(length - 1, p + NEIGHBOURHOOD)) {
                if (q == p) continue
                val other = line(q)
                if (other.strength == 0f) continue
                val distance = abs(p - q)
                val ripple = when {
                    distance <= CLOSE_RIPPLE -> CLOSE_RIPPLE_RATIO
                    distance <= NEAR_RIPPLE -> NEAR_RIPPLE_RATIO
                    else -> FAR_RIPPLE_RATIO
                }
                if (step(p) < step(q) * CLEAN_RATIO) return false
                if (step(p) < step(q) * ripple && !clean) return false

                // Blurred boundaries spread to neighbours in the same direction, so keep only the strongest.
                // The two sides of a thin border have little change between them or opposite directions, so keep both.
                val stronger = other.strength > line.strength || (other.strength == line.strength && q < p)
                if (stronger && distance <= BLUR_WIDTH &&
                    sameDirection(axis, p, q, spanStart, spanEnd) &&
                    (min(p, q) + 1 until max(p, q)).none { line(it).strength < line.strength * GAP_RATIO }
                ) return false
            }
            return true
        }
    }

    /**
     * Returns the boundary that attracts [raw] most, or null if none reaches it.
     *
     * Image borders and long, clear boundaries reach [radius] pixels. Short or faint ones, such as lines inside
     * an icon, reach less far and lose to stronger ones at the same distance. Positions to [skip] are left out.
     */
    public fun snap(axis: Axis, raw: Float, radius: Float, span: IntRange, skip: (Int) -> Boolean = { false }): SnapTarget? {
        val length = if (axis == Axis.VERTICAL) image.width else image.height
        val crossLength = if (axis == Axis.VERTICAL) image.height else image.width
        val spanLength = min(span.last + 1, crossLength) - max(span.first, 0)
        return candidates(axis, ceil(raw - radius).toInt()..floor(raw + radius).toInt(), span)
            .map {
                val isBorder = it.position == 0 || it.position == length
                SnapTarget(it.position, if (isBorder) 1f else (it.score * spanLength / LONG_ENOUGH).coerceIn(MIN_PULL, 1f))
            }
            .filter { abs(it.position - raw) <= radius * it.pull && !skip(it.position) }
            .minByOrNull { abs(it.position - raw) / it.pull }
    }

    /**
     * Moves a boundary so that no half-covered pixels stay in the crop.
     *
     * Smooth edges often end inside a pixel, which then shows a mix of both colours. Both of its sides are
     * equally close to the real edge, but only one leaves no faint line. [keepsAfter] is true for left and top edges,
     * which keep what follows them. Boundaries without such a pixel are returned unchanged.
     */
    public fun withoutBlend(axis: Axis, position: Int, span: IntRange, keepsAfter: Boolean): Int {
        val mixed = when {
            isBlend(axis, position, span) -> position
            isBlend(axis, position - 1, span) -> position - 1
            else -> return position
        }
        return if (keepsAfter) mixed + 1 else mixed
    }

    /** Whether the line of pixels at [at] is a mix of two uniform areas beside it. */
    private fun isBlend(axis: Axis, at: Int, span: IntRange): Boolean {
        val length = if (axis == Axis.VERTICAL) image.width else image.height
        val crossLength = if (axis == Axis.VERTICAL) image.height else image.width
        if (at < 2 || at > length - 3) return false
        val step = if (axis == Axis.VERTICAL) 1 else image.width
        val stride = if (axis == Axis.VERTICAL) image.width else 1
        val pixels = image.argb
        var changed = 0
        var mixed = 0
        for (i in max(0, span.first)..min(span.last, crossLength - 1)) {
            val index = at * step + i * stride
            val before = pixels[index - step]
            val after = pixels[index + step]
            if (colorChange(before, after) < MIN_BLEND) continue
            changed++
            val flat = colorChange(pixels[index - 2 * step], before) <= UNIFORM && colorChange(after, pixels[index + 2 * step]) <= UNIFORM
            if (flat && isBetween(pixels[index], before, after)) mixed++
        }
        return changed >= MIN_RUN / 2 && mixed >= changed * BLEND_SHARE
    }

    private fun isBetween(color: Int, a: Int, b: Int): Boolean {
        for (shift in 0..16 step 8) {
            val from = a shr shift and 0xFF
            val to = b shr shift and 0xFF
            if ((color shr shift and 0xFF) !in min(from, to) - 1..max(from, to) + 1) return false
        }
        return colorChange(a, color) >= MIN_CHANGE && colorChange(color, b) >= MIN_CHANGE
    }

    /** The parts of a boundary line where the colour clearly changes, along the whole image. */
    internal fun runs(axis: Axis, position: Int): List<IntRange> {
        val runs = ArrayList<IntRange>()
        measure(axis, position, 0, if (axis == Axis.VERTICAL) image.height else image.width) { start, end -> runs += start until end }
        return runs
    }

    private class Line(val score: Float, val strength: Float)

    /**
     * Measures the colour change along one boundary line.
     *
     * Averages blocks of [BLOCK] pixels first to cancel compression noise, which keeps faint boundaries visible.
     * Most pixels in a block must change in the same direction, and blocks must agree over a long enough run.
     * That rules out broken text strokes and the random directions of photo texture. Reports every such run to [onRun].
     */
    private inline fun measure(axis: Axis, position: Int, spanStart: Int, spanEnd: Int, onRun: (Int, Int) -> Unit = { _, _ -> }): Line {
        val spanLength = spanEnd - spanStart
        val minRun = min(MIN_RUN, max(1, spanLength / 2))
        var total = 0f
        var strength = 0f

        var runStart = -1
        var lastHit = -1
        var runScore = 0f
        var runStrength = 0f
        var meanR = 0f
        var meanG = 0f
        var meanB = 0f

        val pixels = image.argb
        val step = if (axis == Axis.VERTICAL) 1 else image.width
        val stride = if (axis == Axis.VERTICAL) image.width else 1

        var start = spanStart
        while (start < spanEnd) {
            val end = min(start + BLOCK, spanEnd)
            val size = end - start
            var sumR = 0
            var sumG = 0
            var sumB = 0
            var index = position * step + start * stride
            repeat(size) {
                val a = pixels[index - step]
                val b = pixels[index]
                index += stride
                if (a != b) {
                    sumR += (b shr 16 and 0xFF) - (a shr 16 and 0xFF)
                    sumG += (b shr 8 and 0xFF) - (a shr 8 and 0xFF)
                    sumB += (b and 0xFF) - (a and 0xFF)
                }
            }
            val change = max(abs(sumR), max(abs(sumG), abs(sumB))).toFloat() / size
            if (change >= MIN_CHANGE && isConsistent(position * step + start * stride, step, stride, size, sumR, sumG, sumB)) {
                if (runStart >= 0 && (start - lastHit > BLOCK || sumR * meanR + sumG * meanG + sumB * meanB <= 0f)) {
                    if (runStart >= 0 && lastHit - runStart >= minRun) {
                        total += runScore
                        strength += runStrength
                        onRun(runStart, lastHit)
                    }
                    runStart = -1
                }
                if (runStart < 0) {
                    runStart = start
                    runScore = 0f
                    runStrength = 0f
                    meanR = 0f
                    meanG = 0f
                    meanB = 0f
                }
                meanR = meanR * DIRECTION_MEMORY + sumR
                meanG = meanG * DIRECTION_MEMORY + sumG
                meanB = meanB * DIRECTION_MEMORY + sumB
                lastHit = end
                val squared = change * change
                runScore += size * squared / (squared + SOFT_CONTRAST * SOFT_CONTRAST)
                runStrength += size * change
            }
            start = end
        }
        if (runStart >= 0 && lastHit - runStart >= minRun) {
            total += runScore
            strength += runStrength
            onRun(runStart, lastHit)
        }
        return Line(total / spanLength, strength / spanLength)
    }

    /** Whether enough pixels in the block agree with the average direction of change. */
    private fun isConsistent(first: Int, step: Int, stride: Int, size: Int, sumR: Int, sumG: Int, sumB: Int): Boolean {
        val pixels = image.argb
        var index = first
        var agreeing = 0
        repeat(size) {
            val a = pixels[index - step]
            val b = pixels[index]
            index += stride
            if (a != b) {
                val dr = (b shr 16 and 0xFF) - (a shr 16 and 0xFF)
                val dg = (b shr 8 and 0xFF) - (a shr 8 and 0xFF)
                val db = (b and 0xFF) - (a and 0xFF)
                if (dr * sumR + dg * sumG + db * sumB > 0) agreeing++
            }
        }
        return agreeing >= size * MIN_AGREEMENT
    }

    /** Whether [q] barely changes in the blocks where [p] changes clearly. */
    private fun isFlat(axis: Axis, p: Int, q: Int, spanStart: Int, spanEnd: Int): Boolean {
        val length = if (axis == Axis.VERTICAL) image.width else image.height
        if (q <= 0 || q >= length) return true
        val pixels = image.argb
        val step = if (axis == Axis.VERTICAL) 1 else image.width
        val stride = if (axis == Axis.VERTICAL) image.width else 1
        var active = 0
        var flat = 0
        var start = spanStart
        while (start < spanEnd) {
            val end = min(start + BLOCK, spanEnd)
            var changeP = 0
            var changeQ = 0
            for (i in start until end) {
                changeP += colorChange(pixels[(p - 1) * step + i * stride], pixels[p * step + i * stride])
                changeQ += colorChange(pixels[(q - 1) * step + i * stride], pixels[q * step + i * stride])
            }
            if (changeP >= MIN_CHANGE * (end - start)) {
                active++
                if (changeQ < FLAT_CHANGE * (end - start)) flat++
            }
            start = end
        }
        return flat >= active * FLAT_SHARE
    }

    private fun sameDirection(axis: Axis, p: Int, q: Int, spanStart: Int, spanEnd: Int): Boolean {
        val pixels = image.argb
        val step = if (axis == Axis.VERTICAL) 1 else image.width
        val stride = if (axis == Axis.VERTICAL) image.width else 1
        var sum = 0L
        for (i in spanStart until spanEnd) {
            val pi = p * step + i * stride
            val qi = q * step + i * stride
            for (shift in 0..16 step 8) {
                val dp = (pixels[pi] shr shift and 0xFF) - (pixels[pi - step] shr shift and 0xFF)
                val dq = (pixels[qi] shr shift and 0xFF) - (pixels[qi - step] shr shift and 0xFF)
                sum += dp * dq
            }
        }
        return sum > 0
    }

    internal companion object {
        /** How far the boundaries for upright and for free crops may lean, in pixels per pixel. */
        const val UPRIGHT = 0.1f
        const val SLANTED = 0.7f

        /** Share of two spans that must be common to use the same search for both. */
        private const val ALMOST_SAME = 0.85f

        /** Number of pixels averaged together. */
        const val BLOCK = 8

        /** Colour changes below this after averaging count as noise (0 to 255). */
        const val MIN_CHANGE = 3f

        /** At least this share of a block must change in the same direction. */
        const val MIN_AGREEMENT = 0.9f

        /** Colour change at which the score reaches one half. */
        const val SOFT_CONTRAST = 8f

        /** Shortest accepted run, slightly longer than strokes of common body text. */
        const val MIN_RUN = 48

        const val REFINE = 2

        /** Above this share of the image, a picture is probably a background. */
        const val MOST_OF_SCREEN = 0.35
        const val DIRECTION_MEMORY = 0.7f

        /** Minimum length of a boundary in pixels, weighted by clarity. */
        const val MIN_WEIGHT = 30f
        const val BLUR_WIDTH = 3

        /** If the change between two boundaries drops below this share of the weaker one, they are separate. */
        const val GAP_RATIO = 0.5f

        /** Reach of compression ripples. JPEG chroma blocks are at most 16 pixels. */
        const val NEIGHBOURHOOD = 16
        const val CLOSE_RIPPLE = 2
        const val CLOSE_RIPPLE_RATIO = 0.6f
        const val NEAR_RIPPLE = 8
        const val NEAR_RIPPLE_RATIO = 0.5f
        const val FAR_RIPPLE_RATIO = 0.25f

        /** In lossless images, a weak boundary only needs this share of the strongest change nearby. */
        const val CLEAN_RATIO = 0.05f
        const val FLAT_CHANGE = 0.5f
        const val FLAT_SHARE = 0.6f

        /** Smallest colour difference between two areas for a pixel in between to count as a mix. */
        const val MIN_BLEND = 8

        /** Colour changes up to this still count as a uniform area. */
        const val UNIFORM = 2

        /** Share of a boundary that must be mixed. The rest may be text or pictures touching it. */
        const val BLEND_SHARE = 0.6f

        /** Weighted length at which a boundary has its full pull. Longer ones gain nothing. */
        const val LONG_ENOUGH = 200f

        /** Pull of the weakest boundaries, so they can still be reached deliberately. */
        const val MIN_PULL = 0.3f
    }
}

private const val TILE = 16

/**
 * Tells whether an image had lossy compression.
 *
 * Looks only at tiles with strong changes, such as around text and borders. In lossless screenshots the
 * background of those tiles is perfectly uniform, while compression leaves small ripples. The median limits the
 * effect of photos. Lossless screenshots that are mostly photo may be misjudged, which only hides faint edges.
 */
internal fun looksCompressed(image: PixelImage): Boolean {
    val columns = image.width / TILE
    val rows = image.height / TILE
    val every = max(1, columns * rows / 6000)
    val shares = ArrayList<Float>()
    for (tile in 0 until columns * rows step every) {
        val left = tile % columns * TILE
        val top = tile / columns * TILE
        var equal = 0
        var slight = 0
        var strong = 0
        for (y in top until top + TILE) for (x in left + 1 until left + TILE) {
            val index = y * image.width + x
            val change = colorChange(image.argb[index - 1], image.argb[index])
            if (change == 0) equal++ else if (change <= 4) slight++ else if (change >= 40) strong++
        }
        if (strong >= 4) shares += equal / (equal + slight + 1f)
    }
    if (shares.size < 8) return false
    shares.sort()
    return shares[shares.size / 2] < 0.8f
}

/** The largest change among the three colour channels. */
private fun colorChange(a: Int, b: Int): Int {
    if (a == b) return 0
    return max(
        abs((b shr 16 and 0xFF) - (a shr 16 and 0xFF)),
        max(abs((b shr 8 and 0xFF) - (a shr 8 and 0xFF)), abs((b and 0xFF) - (a and 0xFF))),
    )
}
