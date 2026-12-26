package magcrop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt
import magcrop.core.CropQuad
import magcrop.core.CropRect
import magcrop.core.CropShape
import magcrop.core.toQuad
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Saves the current crop, and lists saved ones for images of the same size. */
@Composable
fun SavedCropsMenu(editor: Editor, saved: SavedCrops) {
    var open by remember(editor) { mutableStateOf(false) }
    val state = editor.state
    Box {
        IconButton({ open = true }, IconButtonDefaults.shapes()) {
            Icon(painterResource(Res.drawable.ic_bookmark), stringResource(Res.string.saved_crops))
        }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            val crops = saved.forSize(editor.image.size)
            val current = SavedCrop(editor.image.size, state.shape)
            DropdownMenuItem(
                text = {
                    Column {
                        Text(stringResource(Res.string.save_crop))
                        if (crops.isEmpty()) {
                            Text(
                                stringResource(Res.string.save_crop_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                onClick = {
                    saved.add(current)
                    open = false
                },
                leadingIcon = { Icon(painterResource(Res.drawable.ic_add), null) },
                enabled = state.isChanged && current !in crops,
            )
            if (crops.isNotEmpty()) HorizontalDivider()
            for (crop in crops) {
                DropdownMenuItem(
                    text = {
                        val (width, height) = crop.shape.outputSize
                        val corner = crop.shape.quad.corners.first()
                        Column {
                            Text(stringResource(Res.string.size, width, height))
                            Text(
                                stringResource(Res.string.saved_crop_position, corner.x.roundToInt(), corner.y.roundToInt()),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                    onClick = {
                        state.apply(crop.shape)
                        open = false
                    },
                    leadingIcon = { Sketch(crop) },
                    trailingIcon = {
                        IconButton({ saved.remove(crop) }, IconButtonDefaults.shapes()) {
                            Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.forget_crop))
                        }
                    },
                )
            }
        }
    }
}

private val CropShape.quad
    get() = when (this) {
        is CropRect -> toQuad()
        is CropQuad -> this
    }

/** A small drawing of where the crop lies in the image. */
@Composable
private fun Sketch(crop: SavedCrop) {
    val image = MaterialTheme.colorScheme.surfaceContainerHighest
    val area = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(40.dp)) {
        val scale = min(size.width / crop.size.width, size.height / crop.size.height)
        val whole = Size(crop.size.width * scale, crop.size.height * scale)
        val origin = Offset((size.width - whole.width) / 2, (size.height - whole.height) / 2)
        drawRect(image, origin, whole)
        val path = Path().apply {
            crop.shape.quad.corners.forEachIndexed { i, it ->
                val x = origin.x + it.x * scale
                val y = origin.y + it.y * scale
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        drawPath(path, area)
    }
}
