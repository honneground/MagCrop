package magcrop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale

val LocalImageStore = staticCompositionLocalOf<ImageStore> { error("No image store") }

/** A result as a whole. Its place is kept until it has been read, and stays empty if that fails. */
@Composable
fun Preview(result: String, description: String, modifier: Modifier = Modifier) {
    val store = LocalImageStore.current
    val image by produceState<ImageBitmap?>(null, result) {
        value = inBackground { store.preview(result) }
    }
    Box(modifier) {
        image?.let { Image(it, description, Modifier.matchParentSize().appearing(), contentScale = ContentScale.FillBounds) }
    }
}

/** Thumbnail of an image. Shows only the background if it cannot be read. */
@Composable
fun Thumbnail(source: String, description: String, modifier: Modifier = Modifier) {
    val store = LocalImageStore.current
    val image by produceState<ImageBitmap?>(null, source) {
        value = inBackground { store.thumbnail(source) }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        image?.let { Image(it, description, Modifier.matchParentSize().appearing(), contentScale = ContentScale.Crop) }
    }
}

/** Fades in what has just been read. */
@Composable
private fun Modifier.appearing(): Modifier {
    val shown = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(Unit) { shown.animateTo(1f, spec) }
    return graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
}
