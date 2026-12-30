package magcrop.desktop

import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import magcrop.core.CropShape
import magcrop.core.EdgeMemory
import magcrop.core.ImageSize
import magcrop.ui.Exported
import magcrop.ui.ImageStore
import magcrop.ui.ImageTooLargeException
import magcrop.ui.LoadedImage
import magcrop.ui.SkiaImages
import magcrop.ui.UnreadableImageException

/** Reads image files and saves results to [folder]. */
class FileStore(private val folder: File) : ImageStore {

    override fun readSize(image: String): ImageSize = read(image, SkiaImages::readSize)

    override fun load(image: String): LoadedImage = read(image, SkiaImages::load)

    override fun export(image: String, crop: CropShape, memory: EdgeMemory?): Exported {
        val result = read(image) { SkiaImages.export(it, crop, memory) }
        val target = save(result.bytes, File(image).nameWithoutExtension + "_crop", result.extension)
        return Exported(target.path, result.crop, result.unsure)
    }

    /** Writes to a temporary file first, so a failure leaves no broken result. Numbers duplicate names. */
    private fun save(bytes: ByteArray, base: String, extension: String): File {
        Files.createDirectories(folder.toPath())
        val temporary = File.createTempFile("magcrop", null, folder)
        try {
            temporary.writeBytes(bytes)
            val target = generateSequence(0) { it + 1 }
                .map { File(folder, if (it == 0) "$base.$extension" else "$base ($it).$extension") }
                .first { !it.exists() }
            return Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE).toFile()
        } finally {
            temporary.delete()
        }
    }

    override fun delete(image: String): Boolean {
        val file = File(image)
        return file.delete() || !file.exists()
    }

    override fun thumbnail(image: String): ImageBitmap? = try {
        read(image, SkiaImages::thumbnail)
    } catch (_: UnreadableImageException) {
        null
    }

    override fun preview(image: String): ImageBitmap? = try {
        read(image, SkiaImages::preview)
    } catch (_: UnreadableImageException) {
        null
    } catch (_: ImageTooLargeException) {
        null
    }

    override fun warn(message: String, cause: Throwable) = System.err.println("$message: $cause")

    private inline fun <T> read(image: String, block: (ByteArray) -> T): T =
        try {
            block(File(image).readBytes())
        } catch (e: IOException) {
            throw UnreadableImageException(image, e)
        } catch (e: IllegalArgumentException) {
            throw UnreadableImageException(image, e)
        } catch (e: OutOfMemoryError) {
            throw ImageTooLargeException(e)
        }
}
