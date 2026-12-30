package magcrop.web

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.js.JsArray
import kotlin.js.get
import magcrop.core.CropShape
import magcrop.core.EdgeMemory
import magcrop.core.ImageSize
import magcrop.ui.Exported
import magcrop.ui.ImageStore
import magcrop.ui.LoadedImage
import magcrop.ui.SkiaImages
import magcrop.ui.UnreadableImageException
import org.khronos.webgl.toByteArray
import org.khronos.webgl.toInt8Array

/** Keeps all files in memory, because a web page has no access to the folders of the user. Nothing is uploaded. */
class WebStore : ImageStore {
    private val sources = HashMap<String, ByteArray>()
    private val results = LinkedHashMap<String, ByteArray>()
    override val downloads get() = true

    /** Forgets everything from before and returns the names for the new images. */
    fun replaceSources(files: JsArray<BrowserFile>): List<String> {
        sources.clear()
        results.clear()
        return List(files.length) { index ->
            val file = files[index]!!
            // The number keeps files with the same name apart.
            "$index/${file.name}".also { sources[it] = file.data.toByteArray() }
        }
    }

    override fun readSize(image: String): ImageSize = read(image, SkiaImages::readSize)

    override fun load(image: String): LoadedImage = read(image, SkiaImages::load)

    override fun export(image: String, crop: CropShape, memory: EdgeMemory?, folder: String?): Exported {
        val result = read(image) { SkiaImages.export(it, crop, memory) }
        val base = image.substringAfter('/').substringBeforeLast('.') + "_crop"
        val name = generateSequence(0) { it + 1 }
            .map { if (it == 0) "$base.${result.extension}" else "$base ($it).${result.extension}" }
            .first { it !in results }
        results[name] = result.bytes
        return Exported(name, result.crop, result.unsure)
    }

    override fun delete(image: String): Boolean {
        results.remove(image)
        return true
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
    }

    override fun download(results: List<String>) {
        for (name in results) this.results[name]?.let { addFile(name, it.toInt8Array()) }
        saveFiles()
    }

    override fun warn(message: String, cause: Throwable) = logWarning("$message: $cause")

    private inline fun <T> read(image: String, block: (ByteArray) -> T): T =
        try {
            block(sources[image] ?: results[image] ?: throw UnreadableImageException(image))
        } catch (e: IllegalArgumentException) {
            throw UnreadableImageException(image, e)
        }
}
