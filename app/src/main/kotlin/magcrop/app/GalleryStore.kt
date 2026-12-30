package magcrop.app

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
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
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TILE_SIZE = 4096
private const val JPEG_QUALITY = 95
private const val FOLDER = "Pictures/MagCrop"
private const val EXIF_DATE = "yyyy:MM:dd HH:mm:ss"
private const val THUMBNAIL_SIZE = 256
private const val PREVIEW_SIZE = 2048

/** Reads images from content URIs and saves results to the gallery. */
class GalleryStore(private val resolver: ContentResolver) : ImageStore {
    override fun readSize(image: String) = resolver.readSize(image.toUri())

    override fun load(image: String) = checkMemory { resolver.loadImage(image.toUri()) }

    override fun export(image: String, crop: CropShape, memory: EdgeMemory?) = checkMemory { resolver.exportCrop(image.toUri(), crop, memory) }

    override fun delete(image: String): Boolean {
        val uri = image.toUri()
        return try {
            resolver.delete(uri, null, null)
            true
        } catch (e: SecurityException) {
            warn("Could not delete", e)
            !resolver.exists(uri) // The user may already have deleted it in the gallery.
        }
    }

    override fun thumbnail(image: String) =
        try {
            resolver.loadThumbnail(image.toUri(), Size(THUMBNAIL_SIZE, THUMBNAIL_SIZE), null).asImageBitmap()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }

    override fun preview(image: String) =
        try {
            checkMemory { resolver.decodeSmall(image.toUri()) }.asImageBitmap()
        } catch (_: UnreadableImageException) {
            null
        } catch (_: ImageTooLargeException) {
            null
        }

    override fun warn(message: String, cause: Throwable) {
        Log.w("MagCrop", message, cause)
    }

    private inline fun <T> checkMemory(block: () -> T): T =
        try {
            block()
        } catch (e: OutOfMemoryError) {
            throw ImageTooLargeException(e)
        }
}

private fun ContentResolver.loadImage(uri: Uri): LoadedImage {
    val bitmap = decodeUpright(uri)
    val detector = bitmap.toDetector()
    return LoadedImage(ImageSize(bitmap.width, bitmap.height), bitmap.toTiles(), detector)
}

private fun Bitmap.toDetector(): EdgeDetector {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    return EdgeDetector(PixelImage(width, height, pixels)).apply { preparePictures() }
}

private fun Bitmap.toTiles(): List<Tile> {
    if (width <= TILE_SIZE && height <= TILE_SIZE) return listOf(Tile(0, 0, apply { setHasMipMap(true) }.asImageBitmap()))
    val tiles = ArrayList<Tile>()
    for (top in 0 until height step TILE_SIZE) for (left in 0 until width step TILE_SIZE) {
        val part = Bitmap.createBitmap(this, left, top, minOf(TILE_SIZE, width - left), minOf(TILE_SIZE, height - top))
        tiles += Tile(left, top, part.apply { setHasMipMap(true) }.asImageBitmap())
    }
    recycle()
    return tiles
}

private fun ContentResolver.readSize(uri: Uri): ImageSize {
    val bounds = readBounds(uri)
    val sideways = (readExif(uri)?.rotationDegrees ?: 0) % 180 != 0
    return if (sideways) ImageSize(bounds.outHeight, bounds.outWidth) else ImageSize(bounds.outWidth, bounds.outHeight)
}

private fun ContentResolver.readBounds(uri: Uri): BitmapFactory.Options {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw UnreadableImageException(uri.toString())
    return bounds
}

/** Decodes a result, which is never rotated, with at most [PREVIEW_SIZE] pixels on each side. */
private fun ContentResolver.decodeSmall(uri: Uri): Bitmap {
    val bounds = readBounds(uri)
    val options = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / inSampleSize > PREVIEW_SIZE) inSampleSize *= 2
    }
    return open(uri).use { BitmapFactory.decodeStream(it, null, options) } ?: throw UnreadableImageException(uri.toString())
}

/** Decodes the image and applies its rotation. */
private fun ContentResolver.decodeUpright(uri: Uri): Bitmap {
    val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val bitmap = open(uri).use { BitmapFactory.decodeStream(it, null, options) } ?: throw UnreadableImageException(uri.toString())
    val exif = readExif(uri) ?: return bitmap
    if (!exif.isFlipped && exif.rotationDegrees == 0) return bitmap
    val matrix = Matrix().apply {
        if (exif.isFlipped) postScale(-1f, 1f)
        postRotate(exif.rotationDegrees.toFloat())
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false)
}

private fun ContentResolver.open(uri: Uri): InputStream =
    try {
        openInputStream(uri)
    } catch (e: IOException) {
        throw UnreadableImageException(uri.toString(), e)
    } catch (e: SecurityException) {
        throw UnreadableImageException(uri.toString(), e)
    } ?: throw UnreadableImageException(uri.toString())

private fun ContentResolver.readExif(uri: Uri): ExifInterface? =
    try {
        open(uri).use { ExifInterface(it) }
    } catch (_: IOException) {
        null // Some formats have no such information. Treat them as not rotated.
    }

private class Format(val mime: String, val extension: String, val compress: Bitmap.CompressFormat, val quality: Int)

/** Keeps the original format. Formats that cannot be written, such as HEIC, become lossless PNG. */
private fun formatFor(mime: String?): Format = when (mime) {
    "image/jpeg" -> Format("image/jpeg", "jpg", Bitmap.CompressFormat.JPEG, JPEG_QUALITY)
    "image/webp" -> Format("image/webp", "webp", losslessWebp(), 100)
    else -> Format("image/png", "png", Bitmap.CompressFormat.PNG, 100)
}

@Suppress("DEPRECATION")
private fun losslessWebp() =
    // On older versions, quality 100 means lossless.
    if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP

fun ContentResolver.exists(uri: Uri): Boolean = query(uri, null, null, null, null)?.use { it.count > 0 } ?: false

private fun ContentResolver.exportCrop(source: Uri, reference: CropShape, memory: EdgeMemory?): Exported {
    val format = formatFor(readBounds(source).outMimeType)
    val full = decodeUpright(source)
    val found = memory?.find(full.toDetector())
    val crop = found?.crop ?: reference
    val cropped = when (crop) {
        is CropRect -> Bitmap.createBitmap(full, crop.left, crop.top, crop.right - crop.left, crop.bottom - crop.top)
        is CropQuad -> full.straightened(crop)
    }

    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, freeName("${baseName(source)}_crop", format.extension))
        put(MediaStore.Images.Media.MIME_TYPE, format.mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val target = insert(collection, values) ?: throw IOException("Cannot create a file in the gallery")
    try {
        val written = (openOutputStream(target) ?: throw IOException("Cannot write $target"))
            .use { cropped.compress(format.compress, format.quality, it) }
        if (!written) throw IOException("Cannot encode as ${format.mime}")
        writeDate(target)
        update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return Exported(target.toString(), crop, found?.unsure.orEmpty())
    } catch (e: Throwable) {
        delete(target, null, null)
        throw e
    }
}

private fun Bitmap.straightened(crop: CropQuad): Bitmap {
    val (width, height) = crop.outputSize
    val result = Bitmap.createBitmap(width, height, config ?: Bitmap.Config.ARGB_8888, hasAlpha(), colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))
    // Beyond the image, its border pixels are repeated.
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    paint.shader = BitmapShader(this, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    Canvas(result).apply {
        concat(Matrix().apply { setValues(crop.toOutput()) })
        drawPaint(paint)
    }
    return result
}

private fun ContentResolver.baseName(uri: Uri): String {
    // For privacy the system photo picker gives a number instead of the file name, so use the capture time.
    val fromPicker = uri.authority == MediaStore.AUTHORITY && uri.pathSegments.firstOrNull()?.startsWith("picker") == true
    val name = if (fromPicker) null else queryColumn(uri, MediaStore.MediaColumns.DISPLAY_NAME) { getString(it) }
    return name?.substringBeforeLast('.')?.ifBlank { null }
        ?: SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(dateTaken(uri) ?: System.currentTimeMillis()))
}

/** Numbers duplicate names. The system does this too but fails after 32, so find a free name here. */
private fun ContentResolver.freeName(base: String, extension: String): String {
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val column = MediaStore.MediaColumns.DISPLAY_NAME
    val taken = HashSet<String>()
    query(collection, arrayOf(column), "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND $column LIKE ?", arrayOf("$FOLDER/", "$base%"), null)
        ?.use { while (it.moveToNext()) taken += it.getString(0) }
    return generateSequence(0) { it + 1 }
        .map { if (it == 0) "$base.$extension" else "$base ($it).$extension" }
        .first { it !in taken }
}

/** Falls back to the modification time when there is no capture time. */
private fun ContentResolver.dateTaken(uri: Uri): Long? =
    queryColumn(uri, MediaStore.MediaColumns.DATE_TAKEN) { getLong(it) }?.takeIf { it > 0 }
        ?: queryColumn(uri, MediaStore.MediaColumns.DATE_MODIFIED) { getLong(it) * 1000 }?.takeIf { it > 0 }

/** Dates the result to now, when it was cropped, and not to when the original was taken. */
private fun ContentResolver.writeDate(target: Uri) {
    val now = Date()
    val date = SimpleDateFormat(EXIF_DATE, Locale.US).format(now)
    // Without a time zone the gallery may not be able to place the image in time.
    val offset = SimpleDateFormat("XXX", Locale.US).format(now).replace("Z", "+00:00")
    openFileDescriptor(target, "rw")?.use { file ->
        ExifInterface(file.fileDescriptor).apply {
            for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED)) setAttribute(tag, date)
            for (tag in listOf(ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED)) setAttribute(tag, offset)
            saveAttributes()
        }
    }
}

private fun <T> ContentResolver.queryColumn(uri: Uri, column: String, read: android.database.Cursor.(Int) -> T): T? =
    try {
        query(uri, arrayOf(column), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.read(0) else null }
    } catch (_: IllegalArgumentException) {
        null // The source does not provide this column.
    }
