package magcrop.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle found again in another image. [unsure] holds the edges that kept their position without a clear match. */
public data class FoundCrop(val crop: CropRect, val unsure: Set<CropEdge>)

/**
 * Remembers what the reference image looks like at each crop edge, to find the same boundaries in similar images.
 *
 * It stores only a few colours, so the reference image itself can be released.
 */
public class EdgeMemory(reference: EdgeDetector, private val crop: CropRect) {
    private val size = ImageSize(reference.image.width, reference.image.height)

    /** Edges on a boundary. The others were placed freely, so there is nothing to look for. */
    private val looks: Map<CropEdge, Look> = CropEdge.entries.mapNotNull { edge ->
        val position = crop[edge]
        val length = size.along(edge.axis)
        val onBoundary = position != 0 && position != length &&
            reference.candidates(edge.axis, position - 1..position + 1, crop.spanAlong(edge)).isNotEmpty()
        if (onBoundary) edge to reference.image.look(edge.axis, position, crop.spanAlong(edge)) else null
    }.toMap()

    /** Finds the crop in [image], which must have the same size as the reference. */
    public fun find(image: EdgeDetector): FoundCrop {
        require(image.image.width == size.width && image.image.height == size.height) { "The image has a different size" }
        var found = crop
        val unsure = LinkedHashSet<CropEdge>()
        // Content usually moves vertically, so settle the top and bottom before looking along the sides.
        for (edge in listOf(CropEdge.TOP, CropEdge.BOTTOM, CropEdge.LEFT, CropEdge.RIGHT)) {
            val look = looks[edge] ?: continue
            val position = match(image, edge, look, found.spanAlong(edge))
            val moved = position?.let { found.moved(edge, it, size) }
            if (moved != null && moved[edge] == position) found = moved else unsure += edge
        }
        return FoundCrop(found, unsure)
    }

    private fun match(image: EdgeDetector, edge: CropEdge, look: Look, span: IntRange): Int? {
        val length = size.along(edge.axis)
        val radius = max(MIN_REACH, (length * REACH).toInt())
        val from = max(1, crop[edge] - radius)
        val to = min(length - 1, crop[edge] + radius)
        val matches = image.candidates(edge.axis, from..to, span).mapNotNull {
            val other = image.image.look(edge.axis, it.position, span)
            val difference = difference(look.before, look.after, other.before, other.after)
            if (difference > MAX_DIFFERENCE) return@mapNotNull null
            val surroundings = difference(look.farBefore, look.farAfter, other.farBefore, other.farAfter)
            it.position to difference + SURROUNDINGS * surroundings + DISTANCE_COST * abs(it.position - crop[edge]) / radius
        }
        val (position, cost) = matches.minByOrNull { it.second } ?: return null
        // Rows of a list can look alike. Guessing between them would be wrong without anyone noticing.
        val ambiguous = position != crop[edge] && matches.any { abs(it.first - position) > SAME_PLACE && it.second < cost + MIN_LEAD }
        return position.takeUnless { ambiguous }
    }

    /** Average colours on both sides of a boundary, in [CELLS] pieces along it: right beside it and further away. */
    private class Look(val before: IntArray, val after: IntArray, val farBefore: IntArray, val farAfter: IntArray)

    private fun PixelImage.look(axis: Axis, position: Int, span: IntRange): Look {
        val length = if (axis == Axis.VERTICAL) width else height
        val start = max(0, span.first)
        val end = min(span.last + 1, if (axis == Axis.VERTICAL) height else width)
        fun side(from: Int, to: Int) = IntArray(CELLS) { cell ->
            var r = 0L
            var g = 0L
            var b = 0L
            var count = 0
            val cellStart = start + (end - start) * cell / CELLS
            val cellEnd = max(cellStart + 1, start + (end - start) * (cell + 1) / CELLS)
            for (across in max(0, from) until min(length, to)) for (along in cellStart until cellEnd) {
                val pixel = if (axis == Axis.VERTICAL) argb[along * width + across] else argb[across * width + along]
                r += pixel shr 16 and 0xFF
                g += pixel shr 8 and 0xFF
                b += pixel and 0xFF
                count++
            }
            if (count == 0) 0 else ((r / count).toInt() shl 16) or ((g / count).toInt() shl 8) or (b / count).toInt()
        }
        // Leaves out the pixel next to the boundary, which may be blended with the other side.
        return Look(
            side(position - 1 - DEPTH, position - 1), side(position + 1, position + 1 + DEPTH),
            side(position - FAR_DEPTH, position - DEPTH), side(position + DEPTH, position + FAR_DEPTH),
        )
    }

    /** 0 if both sides look the same, 1 if nothing matches. The better side counts more, as the content often differs. */
    private fun difference(beforeA: IntArray, afterA: IntArray, beforeB: IntArray, afterB: IntArray): Float {
        val before = mismatch(beforeA, beforeB)
        val after = mismatch(afterA, afterB)
        return min(before, after) * (1 - WORSE_SIDE) + max(before, after) * WORSE_SIDE
    }

    private fun mismatch(a: IntArray, b: IntArray): Float {
        var sum = 0f
        for (i in a.indices) {
            var change = 0
            for (shift in 0..16 step 8) change = max(change, abs((a[i] shr shift and 0xFF) - (b[i] shr shift and 0xFF)))
            sum += min(1f, change / DIFFERENT)
        }
        return sum / a.size
    }

    private fun ImageSize.along(axis: Axis) = if (axis == Axis.VERTICAL) width else height

    private companion object {
        /** How far a boundary may have moved, as a share of the image. */
        const val REACH = 0.06f
        const val MIN_REACH = 24

        /** Pixels compared on each side of a boundary. */
        const val DEPTH = 3
        const val FAR_DEPTH = 40
        const val CELLS = 24

        /** Colour change at which a piece counts as completely different (0 to 255). */
        const val DIFFERENT = 48f
        const val WORSE_SIDE = 0.4f
        const val MAX_DIFFERENCE = 0.35f

        /** Prefers nearby boundaries when several look alike. */
        const val DISTANCE_COST = 0.15f

        /** Weight of the wider surroundings. They only help to choose, because the content may differ. */
        const val SURROUNDINGS = 1f

        /** The best match must beat others further than [SAME_PLACE] pixels away by this much. */
        const val MIN_LEAD = 0.04f
        const val SAME_PLACE = 6
    }
}
