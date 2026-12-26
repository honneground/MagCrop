package magcrop.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the card, picture or other framed area around a point, so one tap can select it.
 *
 * Measures on its own, so it can run on another thread than [detector].
 */
public class AreaFinder(detector: EdgeDetector) {
    private val pictures = detector.pictures
    private val surePictures = detector.surePictures
    private val detector = EdgeDetector(detector.image)
    private val size = ImageSize(detector.image.width, detector.image.height)

    /**
     * Returns the picture at [point], or else the smallest area around it with a boundary on all four sides.
     * Null if there is none.
     *
     * With [beyond], only areas that contain it and are clearly larger count. Tapping again can then step outwards.
     */
    public fun find(point: Point, beyond: CropRect? = null): CropRect? {
        val x = point.x.toInt()
        val y = point.y.toInt()
        if (x !in 0 until size.width || y !in 0 until size.height) return null
        val picture = pictures.filter { point.x >= it.left && point.x < it.right && point.y >= it.top && point.y < it.bottom }
            .filter { beyond == null || it.isAround(beyond) }.minByOrNull { it.area }
        if (picture != null && picture in surePictures && beyond == null) return refine(picture)
        return listOfNotNull(picture?.let(::refine), findFramed(x, y, beyond)).minByOrNull { it.area }
    }

    private fun findFramed(x: Int, y: Int, beyond: CropRect?): CropRect? {
        val lefts = sides(Axis.VERTICAL, x, y, before = true)
        val rights = sides(Axis.VERTICAL, x, y, before = false)
        val tops = sides(Axis.HORIZONTAL, y, x, before = true)
        val bottoms = sides(Axis.HORIZONTAL, y, x, before = false)
        val shortest = max(MIN_SIDE, min(size.width, size.height) / MIN_SHARE)

        var best: CropRect? = null
        var bestCost = Float.MAX_VALUE
        for (left in lefts) for (right in rights) {
            val width = right.position - left.position
            if (width < shortest) continue
            for (top in tops) {
                if (!top.covers(left.position, right.position)) continue
                for (bottom in bottoms) {
                    val height = bottom.position - top.position
                    val area = width.toFloat() * height
                    if (height < shortest || area >= bestCost) continue
                    if (!bottom.covers(left.position, right.position)) continue
                    if (!left.covers(top.position, bottom.position) || !right.covers(top.position, bottom.position)) continue
                    val rect = CropRect(left.position, top.position, right.position, bottom.position)
                    if (rect.fills(size) || beyond != null && !rect.isAround(beyond)) continue
                    val open = listOf(left to top, right to top, left to bottom, right to bottom)
                        .count { (side, end) -> !side.meets(end) }
                    // Outwards, such a mixture would mostly be the old area with one side moved.
                    if (beyond != null && open > 0) continue
                    val cost = area * (1 + open * OPEN_CORNER)
                    if (cost >= bestCost) continue
                    best = rect
                    bestCost = cost
                }
            }
        }
        return best?.let(::refine)
    }

    /** Boundaries in one direction from the point, nearest first, ending with the image border. */
    private fun sides(axis: Axis, from: Int, across: Int, before: Boolean): List<Side> {
        val length = if (axis == Axis.VERTICAL) size.width else size.height
        val crossLength = if (axis == Axis.VERTICAL) size.height else size.width
        // Any boundary of an area around the point passes close to it in the other direction.
        val window = max(0, across - WINDOW)..min(crossLength - 1, across + WINDOW)
        val range = if (before) 1..from else from + 1 until length
        val found = detector.candidates(axis, range, window).let { if (before) it.asReversed() else it }
        return found.take(MAX_SIDES).map { Side(it.position, detector.runs(axis, it.position)) } + Side(if (before) 0 else length, null)
    }

    /** [runs] holds the clear parts of the line. Image borders have none, because they are always clear. */
    private class Side(val position: Int, private val runs: List<IntRange>?) {
        fun covers(from: Int, to: Int): Boolean {
            if (runs == null) return true
            // Rounded corners bend away from the line.
            val corner = min(MAX_CORNER, (to - from) / 5)
            val first = from + corner
            val last = to - corner
            return runs.sumOf { max(0, min(it.last + 1, last) - max(it.first, first)) } >= (last - first) * MIN_COVER
        }

        private fun reaches(at: Int) = runs == null || runs.any { at in it.first - SAME..it.last + SAME }

        /**
         * Whether both lines end at their common corner, or both stop early because it is rounded.
         *
         * If only one gets there, they probably belong to different areas.
         */
        fun meets(other: Side) = reaches(other.position) == other.reaches(position)
    }

    private fun CropRect.fills(size: ImageSize) = left == 0 && top == 0 && right == size.width && bottom == size.height

    /** Stepping outwards should visibly change the selection. */
    private fun CropRect.isAround(other: CropRect): Boolean =
        other.left - left >= -SAME && other.top - top >= -SAME && right - other.right >= -SAME && bottom - other.bottom >= -SAME &&
            area >= other.area * MIN_GROWTH

    /** Measures again along the final sides, where the boundary may be clearer than near the point. */
    private fun refine(rect: CropRect): CropRect = CropEdge.entries.fold(detector.clearest(rect)) { result, edge ->
        val length = if (edge.axis == Axis.VERTICAL) size.width else size.height
        val position = result[edge]
        if (position == 0 || position == length) result
        else result.moved(edge, detector.withoutBlend(edge.axis, position, result.spanAlong(edge), edge.keepsAfter), size)
    }

    private companion object {
        /** Smallest side in pixels, and as a share of the shorter image side. Avoids selecting icons and letters. */
        const val MIN_SIDE = 48
        const val MIN_SHARE = 12

        /** Half the length on which a boundary must be visible beside the point. */
        const val WINDOW = 64
        const val MAX_SIDES = 24
        const val MIN_COVER = 0.8f
        const val MAX_CORNER = 60
        const val SAME = 8
        const val MIN_GROWTH = 1.15f

        /** Makes an area count as this much larger for each corner where its sides do not meet. */
        const val OPEN_CORNER = 0.5f
    }
}
