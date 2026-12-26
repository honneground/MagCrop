package magcrop.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.EdgeDetector
import magcrop.core.EdgeMemory
import magcrop.core.ImageSize
import magcrop.core.PixelImage
import magcrop.ui.Exported
import magcrop.ui.ImageStore
import magcrop.ui.ImageTooLargeException
import magcrop.ui.LoadedImage
import magcrop.ui.Tile
import magcrop.ui.UnreadableImageException
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

private const val TILE_SIZE = 4096
private const val THUMBNAIL_SIZE = 256
private const val JPEG_QUALITY = 95

/** Reads image files and saves results to [folder]. */
class FileStore(private val folder: File) : ImageStore {

    override fun readSize(image: String): ImageSize = openCodec(image).use { codec ->
        if (codec.encodedOrigin.swapsWidthHeight()) ImageSize(codec.height, codec.width) else ImageSize(codec.width, codec.height)
    }

    override fun load(image: String): LoadedImage = checkMemory {
        val bitmap = decodeUpright(image)
        LoadedImage(ImageSize(bitmap.width, bitmap.height), bitmap.toTiles(), bitmap.toDetector())
    }

    override fun export(image: String, crop: CropShape, memory: EdgeMemory?): Exported = checkMemory {
        val format = openCodec(image).use { it.encodedImageFormat }
        val full = decodeUpright(image)
        val found = memory?.find(full.toDetector())
        val shape = found?.crop ?: crop
        val (encoding, extension) = when (format) {
            EncodedImageFormat.JPEG -> EncodedImageFormat.JPEG to "jpg"
            EncodedImageFormat.WEBP -> EncodedImageFormat.WEBP to "webp"
            else -> EncodedImageFormat.PNG to "png"
        }
        // Quality 100 means lossless for WebP. PNG ignores it.
        val quality = if (encoding == EncodedImageFormat.JPEG) JPEG_QUALITY else 100
        val data = full.cropped(shape).use { Image.makeFromBitmap(it).use { cropped -> cropped.encodeToData(encoding, quality) } }
            ?: throw IOException("Cannot encode as $encoding")
        val source = File(image)
        val target = save(data.bytes, source.nameWithoutExtension + "_crop", extension)
        target.setLastModified(source.lastModified())
        Exported(target.path, shape, found?.unsure.orEmpty())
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
        val bitmap = decodeUpright(image)
        val scale = min(1f, THUMBNAIL_SIZE / min(bitmap.width, bitmap.height).toFloat())
        val small = newBitmap(max(1, (bitmap.width * scale).roundToInt()), max(1, (bitmap.height * scale).roundToInt()), bitmap.imageInfo)
        Image.makeFromBitmap(bitmap).use {
            Canvas(small).drawImageRect(
                it, Rect.makeWH(bitmap.width.toFloat(), bitmap.height.toFloat()), Rect.makeWH(small.width.toFloat(), small.height.toFloat()),
                SamplingMode.MITCHELL, null, true,
            )
        }
        Image.makeFromBitmap(small).toComposeImageBitmap()
    } catch (_: UnreadableImageException) {
        null
    }

    override fun warn(message: String, cause: Throwable) = System.err.println("$message: $cause")

    private inline fun <T> checkMemory(block: () -> T): T =
        try {
            block()
        } catch (e: OutOfMemoryError) {
            throw ImageTooLargeException(e)
        }
}

private fun openCodec(image: String): Codec =
    try {
        Codec.makeFromData(Data.makeFromBytes(File(image).readBytes()))
    } catch (e: IOException) {
        throw UnreadableImageException(image, e)
    } catch (e: IllegalArgumentException) {
        throw UnreadableImageException(image, e)
    }

/** Decodes the image in its own colour space and applies its rotation. */
private fun decodeUpright(image: String): Bitmap = openCodec(image).use { codec ->
    val info = ImageInfo(
        codec.width, codec.height, ColorType.N32,
        if (codec.imageInfo.colorAlphaType == ColorAlphaType.OPAQUE) ColorAlphaType.OPAQUE else ColorAlphaType.PREMUL,
        codec.imageInfo.colorSpace ?: ColorSpace.sRGB,
    )
    val bitmap = Bitmap().apply { allocPixels(info) }
    try {
        codec.readPixels(bitmap)
    } catch (e: IllegalArgumentException) {
        throw UnreadableImageException(image, e)
    }
    val origin = codec.encodedOrigin
    if (origin == EncodedOrigin.TOP_LEFT) return bitmap
    val sideways = origin.swapsWidthHeight()
    val width = if (sideways) codec.height else codec.width
    val height = if (sideways) codec.width else codec.height
    newBitmap(width, height, info).also { bitmap.drawTo(it, origin.toMatrix(width, height), SamplingMode.DEFAULT) }
}

private fun newBitmap(width: Int, height: Int, like: ImageInfo) = Bitmap().apply { allocPixels(like.withWidthHeight(width, height)) }

private fun Bitmap.drawTo(target: Bitmap, matrix: Matrix33, sampling: SamplingMode) {
    Image.makeFromBitmap(this).use { image ->
        val area = Rect.makeWH(width.toFloat(), height.toFloat())
        Canvas(target).concat(matrix).drawImageRect(image, area, area, sampling, Paint().apply { isAntiAlias = false }, true)
    }
}

private fun Bitmap.cropped(crop: CropShape): Bitmap {
    val (width, height) = crop.outputSize
    val result = newBitmap(width, height, imageInfo)
    when (crop) {
        is CropRect -> drawTo(result, Matrix33.makeTranslate(-crop.left.toFloat(), -crop.top.toFloat()), SamplingMode.DEFAULT)
        is CropQuad -> drawTo(result, crop.toOutput().let { m -> Matrix33(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]) }, SamplingMode.LINEAR)
    }
    return result
}

private fun Bitmap.toTiles(): List<Tile> {
    if (width <= TILE_SIZE && height <= TILE_SIZE) return listOf(Tile(0, 0, asComposeImageBitmap()))
    val tiles = ArrayList<Tile>()
    for (top in 0 until height step TILE_SIZE) for (left in 0 until width step TILE_SIZE) {
        val part = CropRect(left, top, min(width, left + TILE_SIZE), min(height, top + TILE_SIZE))
        tiles += Tile(left, top, cropped(part).asComposeImageBitmap())
    }
    return tiles
}

private fun Bitmap.toDetector(): EdgeDetector {
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
    val bytes = readPixels(info, width * 4, 0, 0) ?: throw IOException("Cannot read the pixels")
    val pixels = IntArray(width * height)
    java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels)
    return EdgeDetector(PixelImage(width, height, pixels))
}
