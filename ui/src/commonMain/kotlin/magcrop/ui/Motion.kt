package magcrop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer

/**
 * Fades from one [content] to the next in the same place, which changes its size smoothly.
 *
 * This happens when the [key] of the [state] changes. Other changes show at once.
 */
@Composable
internal fun <T> Swap(
    state: T,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    key: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        state,
        modifier,
        transitionSpec = {
            // On the web, texts are empty until they have been loaded.
            if (key(initialState) == "") EnterTransition.None togetherWith ExitTransition.None using null
            else fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) using SizeTransform(clip = false) { _, _ -> motion.defaultEffectsSpec() }
        },
        contentAlignment = alignment,
        contentKey = key,
    ) { content(it) }
}

/** Unfolds the [content] while it is [shown]. */
@Composable
internal fun Unfold(shown: Boolean, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        shown,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultEffectsSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) { content() }
}

/**
 * Fades from the last [look] of the whole [content] to the next one.
 *
 * A picture of the last look fades out on top, because some components change their colours at their own pace.
 */
@Composable
internal fun <T : Any> FadingLook(look: T, content: @Composable (T) -> Unit) {
    var shown by remember { mutableStateOf(look) }
    var isRecording by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val opacity = remember { Animatable(0f) }
    val layer = rememberGraphicsLayer()
    LaunchedEffect(look) {
        if (look != shown) {
            isRecording = true
            // The next frame is recorded, and complete when the one after it begins.
            repeat(2) { withFrameNanos {} }
            picture = layer.toImageBitmap()
            opacity.snapTo(1f)
            shown = look
        }
        // Also goes on with a fade that was interrupted by a change that was taken back.
        opacity.animateTo(0f, MotionScheme.expressive().defaultEffectsSpec())
        picture = null
        isRecording = false
    }
    val withPicture = Modifier.drawWithContent {
        fun ContentDrawScope.draw() {
            drawContent()
            picture?.let { drawImage(it, alpha = opacity.value.coerceIn(0f, 1f)) }
        }
        if (isRecording) {
            layer.record { this@drawWithContent.draw() }
            drawLayer(layer)
        } else {
            draw()
        }
    }
    Box(withPicture, propagateMinConstraints = true) { content(shown) }
}
