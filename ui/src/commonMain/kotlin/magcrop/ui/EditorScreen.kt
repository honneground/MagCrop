package magcrop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilledTonalToggleButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.max
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropRect
import magcrop.core.get
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val SidePaneWidth = 360.dp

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
    val plan = if (editor.isBatch) session.plan(editor.image.size) else emptyList()
    val canvas = @Composable { canvasModifier: Modifier ->
        CropCanvas(
            editor,
            canvasModifier.clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    }
    AdaptiveLayout(modifier) { sideBySide ->
        if (sideBySide) {
            Row {
                canvas(Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, top = 8.dp, bottom = 16.dp))
                Column(Modifier.width(SidePaneWidth).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EditorBar(editor, onClose)
                    if (editor.isBatch) BatchGrid(editor, plan, onSelect, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    EditorActions(editor, plan, saving, onExport)
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EditorBar(editor, onClose)
                canvas(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp))
                if (editor.isBatch) BatchStrip(editor, plan, onSelect)
                EditorActions(editor, plan, saving, onExport)
            }
        }
    }
}

@Composable
private fun EditorBar(editor: Editor, onClose: () -> Unit) {
    val crop = editor.state.crop
    TopAppBar(
        title = {
            Text(
                if (editor.session.isBatch) stringResource(Res.string.thumbnail, editor.item.index + 1) else stringResource(Res.string.crop),
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
        },
        subtitle = { Text(stringResource(Res.string.size, crop.right - crop.left, crop.bottom - crop.top)) },
        navigationIcon = {
            IconButton(onClose, IconButtonDefaults.shapes()) {
                Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.close))
            }
        },
        actions = {
            FilledTonalIconButton(editor.state::undo, IconButtonDefaults.shapes(), enabled = editor.state.canUndo) {
                Icon(painterResource(Res.drawable.ic_undo), stringResource(Res.string.undo))
            }
        },
        titleHorizontalAlignment = Alignment.CenterHorizontally,
        // The scaffold already keeps clear of the system bars.
        windowInsets = WindowInsets(0),
    )
}

@Composable
private fun EditorActions(editor: Editor, plan: List<Pair<BatchItem, CropRect?>>, saving: Boolean, onExport: () -> Unit) {
    Column(Modifier.widthIn(max = MaxActionWidth).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        EdgeToolbar(editor)
        val count = plan.count { it.second != null }
        PrimaryAction(
            when {
                saving -> stringResource(Res.string.saving)
                editor.isBatch -> pluralStringResource(Res.plurals.crop_all, count, count)
                editor.reviewing != null -> stringResource(Res.string.save_review)
                else -> stringResource(Res.string.crop)
            },
            onExport,
            enabled = !saving,
            icon = Res.drawable.ic_crop,
        )
    }
}

/** Says what the selected image does and which images will be left out. */
@Composable
private fun BatchHint(editor: Editor, plan: List<Pair<BatchItem, CropRect?>>) {
    val skipped = plan.count { it.second == null }
    val unreadable = editor.session.items.count { it.size == null }
    val hints = listOfNotNull(
        stringResource(if (editor.session.snapEach) Res.string.snap_each_hint else Res.string.reference_hint),
        if (skipped > 0) stringResource(Res.string.skip_hint, skipped) else null,
        if (unreadable > 0) stringResource(Res.string.unreadable_hint, unreadable) else null,
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(
            hints.joinToString(" · "),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (skipped + unreadable > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val snapEach = editor.session.snapEach
        FilledTonalToggleButton(snapEach, { editor.session.snapEach = it }) { Text(stringResource(Res.string.snap_each)) }
    }
}

/** Index of the first image to show, so the selected one is in view with some before it. */
private fun startIndex(editor: Editor, plan: List<Pair<BatchItem, CropRect?>>) = max(0, plan.indexOfFirst { it.first == editor.item } - 2)

/** The images of this batch in one row. */
@Composable
private fun BatchStrip(editor: Editor, plan: List<Pair<BatchItem, CropRect?>>, onSelect: (BatchItem) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        BatchHint(editor, plan)
        LazyRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            state = rememberLazyListState(remember(editor) { startIndex(editor, plan) }),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(plan, key = { it.first.index }) { (item, crop) ->
                BatchThumbnail(item, item == editor.item, crop != null, onSelect, Modifier.size(if (item == editor.item) 64.dp else 56.dp))
            }
        }
    }
}

/** The images of this batch in a grid, for the side pane. */
@Composable
private fun BatchGrid(editor: Editor, plan: List<Pair<BatchItem, CropRect?>>, onSelect: (BatchItem) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        BatchHint(editor, plan)
        LazyVerticalGrid(
            GridCells.Adaptive(72.dp),
            Modifier.weight(1f).padding(top = 8.dp),
            state = rememberLazyGridState(remember(editor) { startIndex(editor, plan) }),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(plan, key = { it.first.index }) { (item, crop) ->
                BatchThumbnail(item, item == editor.item, crop != null, onSelect, Modifier.aspectRatio(1f))
            }
        }
    }
}

/** Tapping an image makes it the reference. Images that will be skipped are dimmed. */
@Composable
private fun BatchThumbnail(item: BatchItem, current: Boolean, included: Boolean, onSelect: (BatchItem) -> Unit, modifier: Modifier) {
    val shape = if (current) MaterialTheme.shapes.largeIncreased else MaterialTheme.shapes.medium
    Thumbnail(
        item.source,
        stringResource(Res.string.thumbnail, item.index + 1),
        modifier
            .clip(shape)
            .then(if (current) Modifier.border(4.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .alpha(if (included) 1f else 0.35f)
            .selectable(selected = current, role = Role.RadioButton) { onSelect(item) },
    )
}

/** Turns snapping on or off and moves the selected edge pixel by pixel. */
@Composable
private fun EdgeToolbar(editor: Editor) {
    val edge = editor.state.selected
    val session = editor.session
    HorizontalFloatingToolbar(expanded = true) {
        FilledTonalIconToggleButton(session.snapEnabled, { session.snapEnabled = it }, IconButtonDefaults.toggleableShapes()) {
            Icon(painterResource(Res.drawable.ic_magnet), stringResource(Res.string.snap))
        }
        Spacer(Modifier.width(8.dp))
        val sideways = edge == null || edge.axis == Axis.VERTICAL
        NudgeButton(editor, -1, if (sideways) Res.string.nudge_left else Res.string.nudge_up, if (sideways) 0f else 90f)
        Text(
            when (edge) {
                null -> stringResource(Res.string.select_edge)
                CropEdge.LEFT -> stringResource(Res.string.edge_left, editor.state.crop[edge])
                CropEdge.TOP -> stringResource(Res.string.edge_top, editor.state.crop[edge])
                CropEdge.RIGHT -> stringResource(Res.string.edge_right, editor.state.crop[edge])
                CropEdge.BOTTOM -> stringResource(Res.string.edge_bottom, editor.state.crop[edge])
            },
            Modifier.align(Alignment.CenterVertically).widthIn(min = 112.dp),
            style = MaterialTheme.typography.labelLargeEmphasized,
            textAlign = TextAlign.Center,
        )
        NudgeButton(editor, 1, if (sideways) Res.string.nudge_right else Res.string.nudge_down, if (sideways) 180f else 270f)
    }
}

@Composable
private fun NudgeButton(editor: Editor, delta: Int, description: StringResource, rotation: Float) {
    IconButton({ editor.state.nudge(delta) }, IconButtonDefaults.shapes(), enabled = editor.state.selected != null) {
        Icon(painterResource(Res.drawable.ic_chevron), stringResource(description), Modifier.rotate(rotation))
    }
}
