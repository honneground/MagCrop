package magcrop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val LocalImageStore = staticCompositionLocalOf<ImageStore> { error("No image store") }

/** Thumbnail of an image. Shows only the background if it cannot be read. */
@Composable
fun Thumbnail(item: BatchItem, description: String, modifier: Modifier = Modifier) {
    val store = LocalImageStore.current
    val image by produceState<ImageBitmap?>(null, item) {
        value = withContext(Dispatchers.IO) { store.thumbnail(item.source) }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        image?.let { Image(it, description, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}
