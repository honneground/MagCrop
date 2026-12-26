package magcrop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.max
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.core.get

@Composable
fun EditorScreen(
    editor: Editor,
    saving: Boolean,
    onClose: () -> Unit,
    onSelect: (BatchItem) -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = editor.session
    val crop = editor.state.crop
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopAppBar(
            title = {
                Text(
                    if (session.isBatch) stringResource(R.string.thumbnail, editor.item.index + 1) else stringResource(R.string.crop),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                )
            },
            subtitle = { Text(stringResource(R.string.size, crop.right - crop.left, crop.bottom - crop.top)) },
            navigationIcon = {
                IconButton(onClose, IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close))
                }
            },
            actions = {
                FilledTonalIconButton(editor.state::undo, IconButtonDefaults.shapes(), enabled = editor.state.canUndo) {
                    Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo))
                }
            },
            titleHorizontalAlignment = Alignment.CenterHorizontally,
            // The scaffold already keeps clear of the system bars.
            windowInsets = WindowInsets(0),
        )

        CropCanvas(
            editor,
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )

        val plan = if (session.isBatch) session.plan(editor.image.size) else emptyList()
        if (session.isBatch) BatchStrip(editor, plan, onSelect)

        Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            EdgeToolbar(editor)
            val count = plan.count { it.second != null }
            PrimaryAction(
                when {
                    saving -> stringResource(R.string.saving)
                    session.isBatch -> pluralStringResource(R.plurals.crop_all, count, count)
                    else -> stringResource(R.string.crop)
                },
                onExport,
                enabled = !saving,
                icon = R.drawable.ic_crop,
            )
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
            color = if (skipped + unreadable > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            state = rememberLazyListState(start),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(plan, key = { it.first.index }) { (item, crop) ->
                val current = item == editor.item
                val shape = if (current) MaterialTheme.shapes.largeIncreased else MaterialTheme.shapes.medium
                Thumbnail(
                    item,
                    stringResource(R.string.thumbnail, item.index + 1),
                    Modifier
                        .size(if (current) 64.dp else 56.dp)
                        .clip(shape)
                        .then(if (current) Modifier.border(4.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                        .alpha(if (crop == null) 0.35f else 1f)
                        .selectable(selected = current, role = Role.RadioButton) { onSelect(item) },
                )
            }
        }
    }
}

/** Turns snapping on or off and moves the selected edge pixel by pixel. */
@Composable
private fun EdgeToolbar(editor: Editor) {
    val edge = editor.state.selected
    val session = editor.session
    HorizontalFloatingToolbar(expanded = true) {
        FilledTonalIconToggleButton(session.snapEnabled, { session.snapEnabled = it }, IconButtonDefaults.toggleableShapes()) {
            Icon(painterResource(R.drawable.ic_magnet), stringResource(R.string.snap))
        }
        Spacer(Modifier.width(8.dp))
        val sideways = edge == null || edge.axis == Axis.VERTICAL
        NudgeButton(editor, -1, if (sideways) R.string.nudge_left else R.string.nudge_up, if (sideways) 0f else 90f)
        Text(
            when (edge) {
                null -> stringResource(R.string.select_edge)
                CropEdge.LEFT -> stringResource(R.string.edge_left, editor.state.crop[edge])
                CropEdge.TOP -> stringResource(R.string.edge_top, editor.state.crop[edge])
                CropEdge.RIGHT -> stringResource(R.string.edge_right, editor.state.crop[edge])
                CropEdge.BOTTOM -> stringResource(R.string.edge_bottom, editor.state.crop[edge])
            },
            Modifier.align(Alignment.CenterVertically).widthIn(min = 112.dp),
            style = MaterialTheme.typography.labelLargeEmphasized,
            textAlign = TextAlign.Center,
        )
        NudgeButton(editor, 1, if (sideways) R.string.nudge_right else R.string.nudge_down, if (sideways) 180f else 270f)
    }
}

@Composable
private fun NudgeButton(editor: Editor, delta: Int, description: Int, rotation: Float) {
    IconButton({ editor.state.nudge(delta) }, IconButtonDefaults.shapes(), enabled = editor.state.selected != null) {
        Icon(painterResource(R.drawable.ic_chevron), stringResource(description), Modifier.rotate(rotation))
    }
}
