package magcrop.ui

import androidx.compose.ui.graphics.ImageBitmap
import magcrop.core.CropRect
import magcrop.core.EdgeDetector
import magcrop.core.ImageSize

/** Part of an image for display. Textures have a size limit, so long images are drawn in tiles. */
class Tile(val left: Int, val top: Int, val bitmap: ImageBitmap)

class LoadedImage(val size: ImageSize, val tiles: List<Tile>, val detector: EdgeDetector)

/** The image cannot be read or is corrupt. */
class UnreadableImageException(image: String, cause: Throwable? = null) : Exception("Cannot read $image", cause)

/** There is not enough memory for the image. */
class ImageTooLargeException(cause: Throwable) : Exception("Image too large", cause)

/**
 * Reads and writes images on one platform. An image is addressed by a content URI on Android and a file path on desktop.
 *
 * All functions block, so call them from a background thread.
 */
interface ImageStore {
    /** Reads only the header and returns the size after rotation. */
    fun readSize(image: String): ImageSize

    fun load(image: String): LoadedImage

    /** Crops the original into a new file and returns its address. Leaves nothing behind on failure. */
    fun export(image: String, crop: CropRect): String

    /** Returns false if the image still exists afterwards. */
    fun delete(image: String): Boolean

    /** Returns null if the image cannot be read. */
    fun thumbnail(image: String): ImageBitmap?

    fun warn(message: String, cause: Throwable)
}
