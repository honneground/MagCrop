package magcrop.ui

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jetbrains.skia.Bitmap

internal actual fun Bitmap.readInts(): IntArray =
    IntArray(width * height).also { ByteBuffer.wrap(checkNotNull(readPixels())).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
