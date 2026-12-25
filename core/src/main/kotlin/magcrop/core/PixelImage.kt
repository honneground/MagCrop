package magcrop.core

/** An ARGB image stored row by row. Edge detection ignores alpha. */
public class PixelImage(
    public val width: Int,
    public val height: Int,
    public val argb: IntArray,
) {
    init {
        require(width > 0 && height > 0) { "Invalid image size: ${width}x$height" }
        require(argb.size == width * height) { "Pixel count does not match the size" }
    }
}

/** Orientation of a crop edge. */
public enum class Axis {
    /** A vertical line positioned by its x coordinate. */
    VERTICAL,

    /** A horizontal line positioned by its y coordinate. */
    HORIZONTAL,
}
