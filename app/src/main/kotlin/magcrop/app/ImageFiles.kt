package magcrop.app

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import magcrop.core.CropRect
import magcrop.core.EdgeDetector
import magcrop.core.ImageSize
import magcrop.core.PixelImage
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Part of an image for display. Textures have a size limit, so long screenshots are drawn in tiles. */
class Tile(val left: Int, val top: Int, val bitmap: ImageBitmap)

class LoadedImage(val uri: Uri, val size: ImageSize, val tiles: List<Tile>, val detector: EdgeDetector)

private const val TILE_SIZE = 4096
private const val JPEG_QUALITY = 95
private const val FOLDER = "Pictures/MagCrop"
private const val EXIF_DATE = "yyyy:MM:dd HH:mm:ss"

fun ContentResolver.loadImage(uri: Uri): LoadedImage {
    val bitmap = decodeUpright(uri)
    val size = ImageSize(bitmap.width, bitmap.height)
    val pixels = IntArray(size.width * size.height)
    bitmap.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
    return LoadedImage(uri, size, bitmap.toTiles(), EdgeDetector(PixelImage(size.width, size.height, pixels)))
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

/** The image cannot be read or is corrupt. */
class UnreadableImageException(uri: Uri, cause: Throwable? = null) : IOException("Cannot read $uri", cause)

/** Reads only the header and returns the size after rotation. */
fun ContentResolver.readSize(uri: Uri): ImageSize {
    val bounds = readBounds(uri)
    val sideways = (readExif(uri)?.rotationDegrees ?: 0) % 180 != 0
    return if (sideways) ImageSize(bounds.outHeight, bounds.outWidth) else ImageSize(bounds.outWidth, bounds.outHeight)
}

private fun ContentResolver.readBounds(uri: Uri): BitmapFactory.Options {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw UnreadableImageException(uri)
    return bounds
}

/** Decodes the image and applies its rotation. */
private fun ContentResolver.decodeUpright(uri: Uri): Bitmap {
    val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val bitmap = open(uri).use { BitmapFactory.decodeStream(it, null, options) } ?: throw UnreadableImageException(uri)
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
        throw UnreadableImageException(uri, e)
    } catch (e: SecurityException) {
        throw UnreadableImageException(uri, e)
    } ?: throw UnreadableImageException(uri)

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

/** The user may already have deleted the result in the gallery. */
fun ContentResolver.exists(uri: Uri): Boolean = query(uri, null, null, null, null)?.use { it.count > 0 } ?: false

/** Crops the original into a new gallery file and returns its address. Leaves nothing behind on failure. */
fun ContentResolver.exportCrop(source: Uri, crop: CropRect): Uri {
    val format = formatFor(readBounds(source).outMimeType)
    val full = decodeUpright(source)
    val cropped = Bitmap.createBitmap(full, crop.left, crop.top, crop.right - crop.left, crop.bottom - crop.top)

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
        copyDate(source, target)
        update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return target
    } catch (e: Throwable) {
        delete(target, null, null)
        throw e
    }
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

/** Keeps the capture time, so results sit next to their originals in the gallery. */
private fun ContentResolver.copyDate(source: Uri, target: Uri) {
    val original = readExif(source)
    var date = original?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        ?: original?.getAttribute(ExifInterface.TAG_DATETIME)
    var offset = original?.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
    if (date == null) {
        val taken = Date(dateTaken(source) ?: return)
        date = SimpleDateFormat(EXIF_DATE, Locale.US).format(taken)
        // Without a time zone the gallery may not be able to place the image in time.
        offset = SimpleDateFormat("XXX", Locale.US).format(taken).replace("Z", "+00:00")
    }
    openFileDescriptor(target, "rw")?.use { file ->
        ExifInterface(file.fileDescriptor).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
            if (offset != null) setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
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
