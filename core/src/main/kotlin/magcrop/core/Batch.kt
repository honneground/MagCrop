package magcrop.core

public data class ImageSize(val width: Int, val height: Int)

/** A crop rectangle. Includes left and top, excludes right and bottom. */
public data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init {
        require(left < right && top < bottom) { "Empty crop rectangle: $this" }
    }

    public fun fits(size: ImageSize): Boolean =
        left >= 0 && top >= 0 && right <= size.width && bottom <= size.height
}

/**
 * Decides which rectangle each image uses.
 *
 * [crops] holds the decisions made so far, one per size. Images of the same size use exactly the same
 * coordinates. Undecided sizes return null and are skipped. Rectangles are never scaled.
 */
public fun planBatch(sizes: List<ImageSize>, crops: Map<ImageSize, CropRect>): List<CropRect?> {
    crops.forEach { (size, crop) -> require(crop.fits(size)) { "Rectangle $crop exceeds image $size" } }
    return sizes.map { crops[it] }
}

/** Sizes that still need a decision and the images that have them, in order of first appearance. */
public fun undecidedSizes(sizes: List<ImageSize>, crops: Map<ImageSize, CropRect>): Map<ImageSize, List<Int>> =
    sizes.indices.groupBy { sizes[it] }.filterKeys { it !in crops }
