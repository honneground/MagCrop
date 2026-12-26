package magcrop.core

import kotlin.math.max
import kotlin.math.min

public data class ImageSize(val width: Int, val height: Int)

/** The part of an image to keep. */
public sealed interface CropShape {
    public val outputSize: ImageSize
    public fun fits(size: ImageSize): Boolean
}

/** A crop rectangle. Includes left and top, excludes right and bottom. */
public data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int) : CropShape {
    init {
        require(left < right && top < bottom) { "Empty crop rectangle: $this" }
    }

    override val outputSize: ImageSize get() = ImageSize(right - left, bottom - top)

    override fun fits(size: ImageSize): Boolean =
        left >= 0 && top >= 0 && right <= size.width && bottom <= size.height
}

/** One edge of the crop rectangle. [keepsAfter] tells whether the crop keeps the pixels after the edge or before it. */
public enum class CropEdge(public val axis: Axis, public val keepsAfter: Boolean) {
    LEFT(Axis.VERTICAL, true),
    TOP(Axis.HORIZONTAL, true),
    RIGHT(Axis.VERTICAL, false),
    BOTTOM(Axis.HORIZONTAL, false),
}

/** Current position of an edge. */
public operator fun CropRect.get(edge: CropEdge): Int = when (edge) {
    CropEdge.LEFT -> left
    CropEdge.TOP -> top
    CropEdge.RIGHT -> right
    CropEdge.BOTTOM -> bottom
}

/** Moves an edge to [position] without leaving the image or shrinking below [minimum] pixels. */
public fun CropRect.moved(edge: CropEdge, position: Int, size: ImageSize, minimum: Int = 1): CropRect = when (edge) {
    CropEdge.LEFT -> copy(left = position.coerceIn(0, max(0, right - minimum)))
    CropEdge.TOP -> copy(top = position.coerceIn(0, max(0, bottom - minimum)))
    CropEdge.RIGHT -> copy(right = position.coerceIn(min(size.width, left + minimum), size.width))
    CropEdge.BOTTOM -> copy(bottom = position.coerceIn(min(size.height, top + minimum), size.height))
}

/** The range the rectangle covers in the direction [edge] runs along. */
public fun CropRect.spanAlong(edge: CropEdge): IntRange =
    if (edge.axis == Axis.VERTICAL) top until bottom else left until right

/**
 * Decides which crop each image uses.
 *
 * [crops] holds the decisions made so far, one per size. Images of the same size use exactly the same
 * coordinates. Undecided sizes return null and are skipped. Crops are never scaled.
 */
public fun planBatch(sizes: List<ImageSize>, crops: Map<ImageSize, CropShape>): List<CropShape?> {
    crops.forEach { (size, crop) -> require(crop.fits(size)) { "Crop $crop exceeds image $size" } }
    return sizes.map { crops[it] }
}

/** Sizes that still need a decision and the images that have them, in order of first appearance. */
public fun undecidedSizes(sizes: List<ImageSize>, crops: Map<ImageSize, CropShape>): Map<ImageSize, List<Int>> =
    sizes.indices.groupBy { sizes[it] }.filterKeys { it !in crops }
