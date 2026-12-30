package magcrop.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.EdgeDetector
import magcrop.core.EdgeMemory
import magcrop.core.ImageSize
import magcrop.core.PixelImage
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.impl.use

private const val TILE_SIZE = 4096
private const val THUMBNAIL_SIZE = 256
private const val PREVIEW_SIZE = 2048
private const val JPEG_QUALITY = 95

/** A cropped image as the content of a file. */
class EncodedCrop(val bytes: ByteArray, val extension: String, val crop: CropShape, val unsure: Set<CropEdge>)

/** Works on the contents of image files. Everything throws an [IllegalArgumentException] if they cannot be read. */
object SkiaImages {
    /** Reads only the header and returns the size after rotation. */
    fun readSize(file: ByteArray): ImageSize = openCodec(file).use { codec ->
        if (codec.encodedOrigin.swapsWidthHeight()) ImageSize(codec.height, codec.width) else ImageSize(codec.width, codec.height)
    }

    fun load(file: ByteArray): LoadedImage {
        val bitmap = decodeUpright(file)
        return LoadedImage(ImageSize(bitmap.width, bitmap.height), bitmap.toTiles(), bitmap.toDetector())
    }

    /** JPEG stays JPEG. Everything else becomes PNG, which is lossless. */
    fun export(file: ByteArray, crop: CropShape, memory: EdgeMemory?): EncodedCrop {
        val format = openCodec(file).use { it.encodedImageFormat }
        val full = decodeUpright(file)
        val found = memory?.find(full.toDetector())
        val shape = found?.crop ?: crop
        return full.cropped(shape).use { bitmap ->
            Image.makeFromBitmap(bitmap).use { image ->
                // Skia can only write lossy WebP, so those images become PNG to keep every pixel.
                val jpeg = if (format == EncodedImageFormat.JPEG) image.encodeToData(EncodedImageFormat.JPEG, JPEG_QUALITY) else null
                val data = jpeg ?: image.encodeToData(EncodedImageFormat.PNG, 100) ?: error("Cannot encode as PNG")
                val extension = if (jpeg != null) "jpg" else "png"
                EncodedCrop(data.bytes, extension, shape, found?.unsure.orEmpty())
            }
        }
    }

    fun thumbnail(file: ByteArray): ImageBitmap = decodeUpright(file).let { it.reduced(THUMBNAIL_SIZE / min(it.width, it.height).toFloat()) }

    /** The whole image with at most [PREVIEW_SIZE] pixels on each side. */
    fun preview(file: ByteArray): ImageBitmap = decodeUpright(file).let { it.reduced(PREVIEW_SIZE / max(it.width, it.height).toFloat()) }

    private fun Bitmap.reduced(wanted: Float): ImageBitmap {
        val bitmap = this
        val scale = min(1f, wanted)
        val small = newBitmap(max(1, (bitmap.width * scale).roundToInt()), max(1, (bitmap.height * scale).roundToInt()), bitmap.imageInfo)
        Image.makeFromBitmap(bitmap).use {
            Canvas(small).drawImageRect(
                it, Rect.makeWH(bitmap.width.toFloat(), bitmap.height.toFloat()), Rect.makeWH(small.width.toFloat(), small.height.toFloat()),
                SamplingMode.MITCHELL, null, true,
            )
        }
        return Image.makeFromBitmap(small).toComposeImageBitmap()
    }
}

private fun openCodec(file: ByteArray): Codec = Codec.makeFromData(Data.makeFromBytes(file))

/** Decodes the image in its own colour space and applies its rotation. */
private fun decodeUpright(file: ByteArray): Bitmap = openCodec(file).use { codec ->
    val info = ImageInfo(
        codec.width, codec.height, ColorType.N32,
        if (codec.imageInfo.colorAlphaType == ColorAlphaType.OPAQUE) ColorAlphaType.OPAQUE else ColorAlphaType.PREMUL,
        codec.imageInfo.colorSpace ?: ColorSpace.sRGB,
    )
    val bitmap = Bitmap().apply { allocPixels(info) }
    codec.readPixels(bitmap)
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
        is CropQuad -> Image.makeFromBitmap(this).use { image ->
            // Beyond the image, its border pixels are repeated.
            val matrix = crop.toOutput().let { m -> Matrix33(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]) }
            Canvas(result).concat(matrix).drawPaint(Paint().apply { shader = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR) })
        }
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
    val argb = Bitmap().apply { allocPixels(ImageInfo(this@toDetector.width, this@toDetector.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)) }
    return argb.use {
        check(Image.makeFromBitmap(this).use { image -> image.readPixels(it, 0, 0) }) { "Cannot read the pixels" }
        EdgeDetector(PixelImage(width, height, it.readInts())).apply { preparePictures() }
    }
}

/** The pixels of a bitmap with 32 bits per pixel. */
internal expect fun Bitmap.readInts(): IntArray
