package magcrop.ui

import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.ImageSize
import magcrop.core.Point

/** Keeps a short text between app starts. Both functions block. */
interface TextFile {
    /** Returns null if nothing was written yet. */
    fun read(): String?
    fun write(text: String)
}

/** A crop to use again on images of the same [size]. */
data class SavedCrop(val size: ImageSize, val shape: CropShape)

/** Frequently used crops, newest first. Call it from the main thread only. */
class SavedCrops(private val file: TextFile, private val scope: CoroutineScope, private val onError: (Exception) -> Unit) {
    private val crops = mutableStateListOf<SavedCrop>()
    private val lock = Mutex()

    init {
        scope.launch {
            try {
                val saved = lock.withLock { withContext(Dispatchers.IO) { file.read() } }.orEmpty().lines().mapNotNull(::parse)
                crops += saved.filter { it !in crops }
            } catch (e: Exception) {
                onError(e)
            }
        }
    }

    /** Crops are never scaled, so only those for the same size can be used. */
    fun forSize(size: ImageSize): List<SavedCrop> = crops.filter { it.size == size }

    fun add(crop: SavedCrop) {
        crops.remove(crop)
        crops.add(0, crop)
        write()
    }

    fun remove(crop: SavedCrop) {
        if (crops.remove(crop)) write()
    }

    private fun write() {
        scope.launch {
            try {
                // Takes the list when it is this job's turn, so the last write always has the latest state.
                lock.withLock {
                    val text = crops.joinToString("\n", transform = ::format)
                    withContext(Dispatchers.IO) { file.write(text) }
                }
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}

/** One line per crop: image width and height, then four numbers for a rectangle or eight for free corners. */
internal fun format(crop: SavedCrop): String {
    val numbers = when (val shape = crop.shape) {
        is CropRect -> listOf(shape.left, shape.top, shape.right, shape.bottom)
        is CropQuad -> shape.corners.flatMap { listOf(it.x, it.y) }
    }
    return (listOf(crop.size.width, crop.size.height) + numbers).joinToString(" ")
}

/** Returns null for lines that make no sense, so one of them does not affect the others. */
internal fun parse(line: String): SavedCrop? {
    val numbers = line.trim().split(' ').map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return null }
    if (numbers.size < 2 || numbers[0] < 1 || numbers[1] < 1) return null
    val size = ImageSize(numbers[0].toInt(), numbers[1].toInt())
    val rest = numbers.drop(2)
    val shape = when (rest.size) {
        4 -> rest.map { it.toInt() }.let { (left, top, right, bottom) -> if (left < right && top < bottom) CropRect(left, top, right, bottom) else null }
        8 -> CropQuad(rest.chunked(2) { (x, y) -> Point(x, y) }).takeIf { it.isUsable() }
        else -> null
    }
    return if (shape != null && shape.fits(size)) SavedCrop(size, shape) else null
}
