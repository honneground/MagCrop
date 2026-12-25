package magcrop.app

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.core.get
import kotlin.math.max

@Composable
fun EditorScreen(
    editor: Editor,
    saving: Boolean,
    onClose: () -> Unit,
    onSelect: (BatchItem) -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val crop = editor.state.crop
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = editor.session.snapEnabled,
                onClick = { editor.session.snapEnabled = !editor.session.snapEnabled },
                label = { Text(stringResource(R.string.snap)) },
            )
            TextButton(onClick = editor.state::undo, enabled = editor.state.canUndo) { Text(stringResource(R.string.undo)) }
        }

        CropCanvas(editor, Modifier.weight(1f).fillMaxWidth())

        val plan = if (editor.session.isBatch) editor.session.plan(editor.image.size) else emptyList()
        if (editor.session.isBatch) BatchStrip(editor, plan, onSelect)

        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                NudgeBar(editor, Modifier.weight(1f))
                Text(
                    stringResource(R.string.size, crop.right - crop.left, crop.bottom - crop.top),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(onClick = onExport, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(
                    when {
                        saving -> stringResource(R.string.saving)
                        editor.session.isBatch -> stringResource(R.string.crop_all, plan.count { it.second != null })
                        else -> stringResource(R.string.crop)
                    },
                )
            }
        }
    }
}

/** The images of this batch. Tapping one makes it the reference. Images that will be skipped are dimmed. */
@Composable
private fun BatchStrip(editor: Editor, plan: List<Pair<BatchItem, CropRect?>>, onSelect: (BatchItem) -> Unit) {
    val skipped = plan.count { it.second == null }
    val unreadable = editor.session.items.count { it.size == null }
    val hints = listOfNotNull(
        stringResource(R.string.reference_hint),
        if (skipped > 0) stringResource(R.string.skip_hint, skipped) else null,
        if (unreadable > 0) stringResource(R.string.unreadable_hint, unreadable) else null,
    )
    val start = remember(editor) { max(0, plan.indexOfFirst { it.first == editor.item } - 2) }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Text(
            hints.joinToString(" · "),
            Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (skipped + unreadable > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            state = rememberLazyListState(start),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(plan, key = { it.first.index }) { (item, crop) ->
                val current = item == editor.item
                val shape = RoundedCornerShape(6.dp)
                Thumbnail(
                    item,
                    stringResource(R.string.thumbnail, item.index + 1),
                    Modifier
                        .size(56.dp)
                        .clip(shape)
                        .then(if (current) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                        .alpha(if (crop == null) 0.35f else 1f)
                        .selectable(selected = current, role = Role.RadioButton) { onSelect(item) },
                )
            }
        }
    }
}

@Composable
private fun NudgeBar(editor: Editor, modifier: Modifier = Modifier) {
    val edge = editor.state.selected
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
        OutlinedButton(onClick = { editor.state.nudge(-1) }, Modifier.semantics { contentDescription = back }) { Text("−1") }
        Text(stringResource(label, editor.state.crop[edge]), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { editor.state.nudge(1) }, Modifier.semantics { contentDescription = forward }) { Text("+1") }
        Spacer(Modifier.width(8.dp))
    }
}
