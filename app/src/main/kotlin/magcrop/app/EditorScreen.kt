package magcrop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import magcrop.core.CropEdge
import magcrop.core.get

@Composable
fun EditorScreen(editor: Editor, saving: Boolean, onClose: () -> Unit, onExport: () -> Unit, modifier: Modifier = Modifier) {
    val crop = editor.crop
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = editor.snapEnabled,
                onClick = { editor.snapEnabled = !editor.snapEnabled },
                label = { Text(stringResource(R.string.snap)) },
            )
            TextButton(onClick = editor::undo, enabled = editor.canUndo) { Text(stringResource(R.string.undo)) }
        }

        CropCanvas(editor, Modifier.weight(1f).fillMaxWidth())

        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                NudgeBar(editor, Modifier.weight(1f))
                Text(
                    stringResource(R.string.size, crop.right - crop.left, crop.bottom - crop.top),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(onClick = onExport, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (saving) R.string.saving else R.string.crop))
            }
        }
    }
}

@Composable
private fun NudgeBar(editor: Editor, modifier: Modifier = Modifier) {
    val edge = editor.selected
    if (edge == null) {
        Text(
            stringResource(R.string.select_edge),
            modifier,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val label = when (edge) {
        CropEdge.LEFT -> R.string.edge_left
        CropEdge.TOP -> R.string.edge_top
        CropEdge.RIGHT -> R.string.edge_right
        CropEdge.BOTTOM -> R.string.edge_bottom
    }
    val back = stringResource(R.string.nudge_back)
    val forward = stringResource(R.string.nudge_forward)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { editor.nudge(-1) }, Modifier.semantics { contentDescription = back }) { Text("−1") }
        Text(stringResource(label, editor.crop[edge]), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { editor.nudge(1) }, Modifier.semantics { contentDescription = forward }) { Text("+1") }
        Spacer(Modifier.width(8.dp))
    }
}
