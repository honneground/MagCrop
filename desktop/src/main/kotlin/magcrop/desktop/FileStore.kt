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
import magcrop.ui.FolderUnavailableException
import magcrop.ui.ImageStore
import magcrop.ui.ImageTooLargeException
import magcrop.ui.LoadedImage
import magcrop.ui.SkiaImages
import magcrop.ui.UnreadableImageException

/** Reads image files and saves results to [standard], unless the user has chosen another folder. */
class FileStore(private val standard: File) : ImageStore {

    override fun readSize(image: String): ImageSize = read(image, SkiaImages::readSize)

    override fun load(image: String): LoadedImage = read(image, SkiaImages::load)

    override fun export(image: String, crop: CropShape, memory: EdgeMemory?, folder: String?): Exported {
        val result = read(image) { SkiaImages.export(it, crop, memory) }
        val target = save(folder, result.bytes, File(image).nameWithoutExtension + "_crop", result.extension)
        return Exported(target.path, result.crop, result.unsure)
    }

    /** A chosen folder is not created again if it is gone, because its drive may only be missing for now. */
    private fun temporaryFile(folder: String?): File {
        if (folder == null) return File.createTempFile("magcrop", null, Files.createDirectories(standard.toPath()).toFile())
        return try {
            File.createTempFile("magcrop", null, File(folder))
        } catch (e: IOException) {
            throw FolderUnavailableException(folder, e)
        }
    }

    /** Writes to a temporary file first, so a failure leaves no broken result. Numbers duplicate names. */
    private fun save(folder: String?, bytes: ByteArray, base: String, extension: String): File {
        val temporary = temporaryFile(folder)
        try {
            temporary.writeBytes(bytes)
            val target = generateSequence(0) { it + 1 }
                .map { File(temporary.parentFile, if (it == 0) "$base.$extension" else "$base ($it).$extension") }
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
