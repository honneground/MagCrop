package magcrop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import magcrop.core.Axis
import magcrop.core.CropEdge
import magcrop.core.CropQuad
import magcrop.core.CropShape
import magcrop.core.SnapLevel
import magcrop.core.get
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val SidePaneWidth = 360.dp
private const val MAX_TILT = 45f

@Composable
fun EditorScreen(
    editor: Editor,
    settings: AppSettings,
    saved: SavedCrops,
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
            settings,
            canvasModifier.clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    }
    AdaptiveLayout(modifier) { sideBySide ->
        if (sideBySide) {
            Row {
                canvas(Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, top = 8.dp, bottom = 16.dp))
                Column(Modifier.width(SidePaneWidth).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EditorBar(editor, saved, onClose)
                    if (editor.isBatch) BatchGrid(editor, plan, onSelect, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    EditorActions(editor, settings, plan, saving, onExport)
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EditorBar(editor, saved, onClose)
                canvas(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp))
                if (editor.isBatch) BatchStrip(editor, plan, onSelect)
                EditorActions(editor, settings, plan, saving, onExport)
            }
        }
    }
}

@Composable
private fun EditorBar(editor: Editor, saved: SavedCrops, onClose: () -> Unit) {
    val (width, height) = editor.state.shape.outputSize
    TopAppBar(
        title = {
            Text(
                if (editor.session.isBatch) stringResource(Res.string.thumbnail, editor.item.index + 1) else stringResource(Res.string.crop),
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
        },
        subtitle = { Text(stringResource(Res.string.size, width, height)) },
        navigationIcon = {
            IconButton(onClose, IconButtonDefaults.shapes()) {
                Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.close))
            }
        },
        actions = {
            SavedCropsMenu(editor, saved)
            FilledTonalIconToggleButton(editor.state.quad != null, editor.state::setFree, IconButtonDefaults.toggleableShapes()) {
                Icon(painterResource(Res.drawable.ic_free), stringResource(Res.string.free_corners))
            }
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
private fun EditorActions(editor: Editor, settings: AppSettings, plan: List<Pair<BatchItem, CropShape?>>, saving: Boolean, onExport: () -> Unit) {
    Column(Modifier.widthIn(max = MaxActionWidth).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val quad = latestQuad(editor.state)
            Unfold(editor.state.quad != null) {
                // The space below belongs to it, so that nothing jumps when it comes and goes.
                if (quad != null) Box(Modifier.padding(bottom = 16.dp)) { TiltSlider(editor.state, quad) }
            }
            EdgeToolbar(editor, settings)
        }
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

/** The free corners, or the last ones while what belongs to them disappears. */
@Composable
private fun latestQuad(state: CropState): CropQuad? {
    val latest = remember(state) { arrayOfNulls<CropQuad>(1) }
    state.quad?.let { latest[0] = it }
    return latest[0]
}

/** Says what the selected image does and which images will be left out. */
@Composable
private fun BatchHint(editor: Editor, plan: List<Pair<BatchItem, CropShape?>>) {
    val skipped = plan.count { it.second == null }
    val unreadable = editor.session.items.count { it.size == null }
    // Only upright edges can be looked up in other images.
    val canSnapEach = editor.state.quad == null
    val hints = listOfNotNull(
        stringResource(if (editor.session.snapEach && canSnapEach) Res.string.snap_each_hint else Res.string.reference_hint),
        if (skipped > 0) stringResource(Res.string.skip_hint, skipped) else null,
        if (unreadable > 0) stringResource(Res.string.unreadable_hint, unreadable) else null,
    )
    val motion = MaterialTheme.motionScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        val color by animateColorAsState(
            if (skipped + unreadable > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            motion.defaultEffectsSpec(),
        )
        Swap(hints.joinToString(" · "), Modifier.weight(1f), Alignment.CenterStart) { Text(it, style = MaterialTheme.typography.bodyMedium, color = color) }
        val snapEach = editor.session.snapEach
        AnimatedVisibility(
            canSnapEach,
            enter = expandHorizontally(motion.defaultEffectsSpec()) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkHorizontally(motion.defaultEffectsSpec()) + fadeOut(motion.fastEffectsSpec()),
        ) {
            FilledTonalToggleButton(snapEach, { editor.session.snapEach = it }, Modifier.padding(start = 12.dp)) { Text(stringResource(Res.string.snap_each)) }
        }
    }
}

/** Index of the first image to show, so the selected one is in view with some before it. */
private fun startIndex(editor: Editor, plan: List<Pair<BatchItem, CropShape?>>) = max(0, plan.indexOfFirst { it.first == editor.item } - 2)

/** The images of this batch in one row. */
@Composable
private fun BatchStrip(editor: Editor, plan: List<Pair<BatchItem, CropShape?>>, onSelect: (BatchItem) -> Unit) {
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
private fun BatchGrid(editor: Editor, plan: List<Pair<BatchItem, CropShape?>>, onSelect: (BatchItem) -> Unit, modifier: Modifier = Modifier) {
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
    val opacity by animateFloatAsState(if (included) 1f else 0.35f, MaterialTheme.motionScheme.defaultEffectsSpec())
    Thumbnail(
        item.source,
        stringResource(Res.string.thumbnail, item.index + 1),
        modifier
            .clip(shape)
            .then(if (current) Modifier.border(4.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .alpha(opacity.coerceIn(0f, 1f))
            .selectable(selected = current, role = Role.RadioButton) { onSelect(item) },
    )
}

/** Sets how edges snap, what the loupe shows and whether corners move, and makes the smallest possible changes. */
@Composable
private fun EdgeToolbar(editor: Editor, settings: AppSettings) {
    val state = editor.state
    HorizontalFloatingToolbar(expanded = true) {
        ChoiceMenu(
            Res.string.snap,
            when (settings.snap) {
                SnapLevel.STRONG -> Res.drawable.ic_magnet_strong
                SnapLevel.SOFT, SnapLevel.OFF -> Res.drawable.ic_magnet
            },
            settings.snap != SnapLevel.OFF,
            listOf(
                Choice(SnapLevel.STRONG, Res.string.snap_strong, Res.string.snap_strong_hint),
                Choice(SnapLevel.SOFT, Res.string.snap_soft, Res.string.snap_soft_hint),
                Choice(SnapLevel.OFF, Res.string.snap_off, Res.string.snap_off_hint),
            ),
            settings.snap,
        ) { settings.snap = it }
        ChoiceMenu(
            Res.string.loupe,
            Res.drawable.ic_loupe,
            settings.loupe != LoupeMode.MIDDLE,
            listOf(
                Choice(LoupeMode.MIDDLE, Res.string.loupe_middle, Res.string.loupe_middle_hint),
                Choice(LoupeMode.FINGER, Res.string.loupe_finger, Res.string.loupe_finger_hint),
                Choice(LoupeMode.BOUNDARY, Res.string.loupe_boundary, Res.string.loupe_boundary_hint),
            ),
            settings.loupe,
        ) { settings.loupe = it }
        FilledTonalIconToggleButton(settings.corners, { settings.corners = it }, IconButtonDefaults.toggleableShapes()) {
            Icon(painterResource(Res.drawable.ic_corners), stringResource(Res.string.drag_corners))
        }
        Spacer(Modifier.width(8.dp))
        val quad = latestQuad(state)
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            state.quad != null,
            transitionSpec = { fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
        ) { free ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (free && quad != null) TiltButtons(state, quad) else EdgeButtons(editor, settings)
            }
        }
    }
}

private class Choice<T>(val value: T, val title: StringResource, val hint: StringResource)

/** A button that opens a menu to pick one of several [choices]. It is highlighted while [active]. */
@Composable
private fun <T> ChoiceMenu(label: StringResource, icon: DrawableResource, active: Boolean, choices: List<Choice<T>>, current: T, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilledTonalIconToggleButton(active, { open = true }, IconButtonDefaults.toggleableShapes()) {
            Swap(icon) { Icon(painterResource(it), stringResource(label)) }
        }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            for (choice in choices) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(choice.title))
                            Text(
                                stringResource(choice.hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                    onClick = {
                        onChoose(choice.value)
                        open = false
                    },
                    modifier = Modifier.semantics { selected = choice.value == current },
                    leadingIcon = { if (choice.value == current) Icon(painterResource(Res.drawable.ic_check), null) else Spacer(Modifier.size(24.dp)) },
                )
            }
        }
    }
}

/** Moves the selected edge to the next boundary when snapping is strong, and pixel by pixel otherwise. */
@Composable
private fun EdgeButtons(editor: Editor, settings: AppSettings) {
    val state = editor.state
    val strong = settings.snap == SnapLevel.STRONG
    val edge = state.selected
    val sideways = edge == null || edge.axis == Axis.VERTICAL
    val back = when {
        strong -> if (sideways) Res.string.next_left else Res.string.next_up
        else -> if (sideways) Res.string.nudge_left else Res.string.nudge_up
    }
    val forward = when {
        strong -> if (sideways) Res.string.next_right else Res.string.next_down
        else -> if (sideways) Res.string.nudge_right else Res.string.nudge_down
    }
    StepButton(back, if (sideways) 0f else 90f, edge != null) { editor.step(-1, settings) }
    Swap(edge) {
        ToolbarLabel(
            when (it) {
                null -> stringResource(Res.string.select_edge)
                CropEdge.LEFT -> stringResource(Res.string.edge_left, state.crop[it])
                CropEdge.TOP -> stringResource(Res.string.edge_top, state.crop[it])
                CropEdge.RIGHT -> stringResource(Res.string.edge_right, state.crop[it])
                CropEdge.BOTTOM -> stringResource(Res.string.edge_bottom, state.crop[it])
            },
        )
    }
    StepButton(forward, if (sideways) 180f else 270f, edge != null) { editor.step(1, settings) }
}

/** Turns the crop by a tenth of a degree. */
@Composable
private fun TiltButtons(state: CropState, quad: CropQuad) {
    StepButton(Res.string.turn_left, 0f) { state.rotate(-0.1f) }
    val tenths = (quad.tilt * 10).roundToInt()
    ToolbarLabel(stringResource(Res.string.tilt, "${if (tenths < 0) "−" else ""}${abs(tenths) / 10}.${abs(tenths) % 10}"))
    StepButton(Res.string.turn_right, 180f) { state.rotate(0.1f) }
}

@Composable
private fun ToolbarLabel(text: String) = Text(
    text,
    Modifier.width(72.dp),
    style = MaterialTheme.typography.labelLargeEmphasized,
    textAlign = TextAlign.Center,
)

@Composable
private fun StepButton(description: StringResource, rotation: Float, enabled: Boolean = true, onClick: () -> Unit) {
    val turned = animateFloatAsState(rotation, MaterialTheme.motionScheme.fastSpatialSpec())
    IconButton(onClick, IconButtonDefaults.shapes(), enabled = enabled) {
        Icon(painterResource(Res.drawable.ic_chevron), stringResource(description), Modifier.graphicsLayer { rotationZ = turned.value })
    }
}

/** Turns the crop to straighten tilted content. Holds at zero, so upright is easy to find again. */
@Composable
private fun TiltSlider(state: CropState, quad: CropQuad) {
    var before by remember { mutableStateOf<CropQuad?>(null) }
    val label = stringResource(Res.string.straighten)
    val slider = rememberSliderState(trackRange = -MAX_TILT..MAX_TILT)
    SideEffect { slider.value = quad.tilt.coerceIn(-MAX_TILT, MAX_TILT) }
    Slider(
        slider,
        onValueChange = {
            // It can still be touched while it disappears.
            if (state.quad == null) return@Slider
            val from = before ?: quad.also { start -> before = start }
            state.tilt(from, if (abs(it) < 0.7f) 0f else it)
        },
        modifier = Modifier.semantics { contentDescription = label },
        onValueChangeFinished = {
            before?.let(state::commit)
            before = null
        },
        track = { SliderDefaults.CenteredTrack(it) },
    )
}
