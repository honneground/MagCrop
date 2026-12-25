package magcrop.app

import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private const val PIXELS = 256

/** Thumbnail of an image. Shows only the background if it cannot be read. */
@Composable
fun Thumbnail(item: BatchItem, description: String, modifier: Modifier = Modifier) {
    val resolver = LocalContext.current.contentResolver
    val image by produceState<ImageBitmap?>(null, item) {
        value = withContext(Dispatchers.IO) {
            try {
                resolver.loadThumbnail(item.uri, Size(PIXELS, PIXELS), null).asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
    Box(modifier.background(Color(0xFF2A2D30))) {
        image?.let { Image(it, description, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}
