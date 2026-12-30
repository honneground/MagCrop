package magcrop.ui

import androidx.compose.ui.graphics.ImageBitmap
import magcrop.core.CropEdge
import magcrop.core.CropShape
import magcrop.core.EdgeDetector
import magcrop.core.EdgeMemory
import magcrop.core.ImageSize

/** Part of an image for display. Textures have a size limit, so long images are drawn in tiles. */
class Tile(val left: Int, val top: Int, val bitmap: ImageBitmap)

class LoadedImage(val size: ImageSize, val tiles: List<Tile>, val detector: EdgeDetector)

/** The file [result] and the crop used for it. [unsure] holds the edges without a clear match in the image. */
class Exported(val result: String, val crop: CropShape, val unsure: Set<CropEdge> = emptySet())

/** The image cannot be read or is corrupt. */
class UnreadableImageException(image: String, cause: Throwable? = null) : Exception("Cannot read $image", cause)

/** There is not enough memory for the image. */
class ImageTooLargeException(cause: Throwable) : Exception("Image too large", cause)

/** The folder that the user has chosen for the results is gone, or the app may no longer write to it. */
class FolderUnavailableException(folder: String, cause: Throwable? = null) : Exception("Cannot save to $folder", cause)

/**
 * Reads and writes images on one platform. An image is addressed by a content URI on Android, a file path on desktop and a made-up name on the web.
 *
 * All functions block, so call them from a background thread.
 */
interface ImageStore {
    /** Reads only the header and returns the size after rotation. */
    fun readSize(image: String): ImageSize

    fun load(image: String): LoadedImage

    /**
     * Crops the original into a new file. Leaves nothing behind on failure.
     *
     * With a [memory], the edges are first looked up again in this image. Free corners are straightened into a rectangle.
     *
     * [folder] is the address of a [Folder], or null for the default one. It is never replaced by another one if it cannot be used.
     */
    fun export(image: String, crop: CropShape, memory: EdgeMemory? = null, folder: String? = null): Exported

    /** Returns false if the image still exists afterwards. */
    fun delete(image: String): Boolean

    /** Returns null if the image cannot be read. */
    fun thumbnail(image: String): ImageBitmap?

    /** The whole image, reduced if it is large, for a look at a result. Returns null if it cannot be read. */
    fun preview(image: String): ImageBitmap?

    /** Whether results stay inside the app until the user downloads them, as in a browser. */
    val downloads: Boolean get() = false

    /** Hands [results] over to the user. Only called if this store [downloads]. */
    fun download(results: List<String>) = Unit

    fun warn(message: String, cause: Throwable)
}
