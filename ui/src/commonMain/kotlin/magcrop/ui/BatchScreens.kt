package magcrop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun ExportingScreen(progress: Screen.Exporting, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    KeepScreenOn()
    val fraction by animateFloatAsState(
        progress.done / progress.total.toFloat(),
        WavyProgressIndicatorDefaults.ProgressAnimationSpec,
    )
    val stroke = with(LocalDensity.current) { Stroke(12.dp.toPx(), cap = StrokeCap.Round) }
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                CircularWavyProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.size(224.dp),
                    stroke = stroke,
                    trackStroke = stroke,
                    wavelength = 48.dp,
                )
                Text(stringResource(Res.string.progress, progress.done, progress.total), style = MaterialTheme.typography.headlineMediumEmphasized)
            }
            Spacer(Modifier.height(32.dp))
            Swap(stringResource(if (progress.cancelling) Res.string.cancelling else Res.string.exporting)) {
                Text(it, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box(Modifier.widthIn(max = MaxActionWidth)) {
            SecondaryAction(stringResource(Res.string.cancel), onCancel, enabled = !progress.cancelling)
        }
    }
}

/** Shows the results, which are in [folder], and what happened to the other images. If this platform [downloads], the results of a batch still have to be fetched with [onDownload]. */
@Composable
fun FinishedScreen(
    session: Session,
    folder: String,
    downloads: Boolean,
    onReview: (BatchItem) -> Unit,
    onContinue: () -> Unit,
    onCropAgain: () -> Unit,
    onRedo: () -> Unit,
    onDone: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saved = session.items.filter { it.outcome is Outcome.Saved }
    val unsure = saved.filter { (it.outcome as Outcome.Saved).needsReview }
    val failed = session.items.filter { it.outcome is Outcome.Failed }
    val skipped = session.items.filter { it.outcome == Outcome.Skipped }
    val unprocessed = session.items.filter { it.outcome == null }
    val rest = skipped.size + unprocessed.size
    val place = when {
        !downloads -> stringResource(Res.string.result_folder, folder)
        session.isBatch -> stringResource(Res.string.result_ready)
        // A single result is downloaded right away.
        else -> stringResource(Res.string.downloaded)
    }

    AdaptiveLayout(modifier.padding(horizontal = 16.dp)) { sideBySide ->
        val sections: LazyListScope.() -> Unit = {
            section(Res.string.result_unsure, unsure, onReview) { stringResource(Res.string.review_hint) }
            section(Res.string.result_failed, failed) { stringResource((it.outcome as Outcome.Failed).reason) }
            section(Res.string.result_skipped, skipped) { stringResource(Res.string.size, it.size!!.width, it.size.height) }
            section(Res.string.result_unprocessed, unprocessed) { stringResource(Res.string.size, it.size!!.width, it.size.height) }
        }
        val actions = @Composable {
            FinishedActions(
                saved = saved.size,
                rest = rest,
                onContinue = onContinue,
                onCropAgain = onCropAgain.takeUnless { session.isBatch },
                // What has been downloaded is out of reach.
                onRedo = onRedo.takeIf { session.isBatch || !downloads },
                onDone = onDone,
                onDownload = onDownload.takeIf { session.isBatch && downloads },
            )
        }
        val list = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Results(saved, Modifier.weight(1f).fillMaxHeight().padding(vertical = 16.dp))
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = list) {
                        item { Summary(saved.size, place) }
                        sections()
                    }
                    actions()
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LazyColumn(Modifier.weight(1f).widthIn(max = MaxListWidth).fillMaxWidth(), verticalArrangement = list) {
                    item {
                        // Leaves some of the list in view, if there is one.
                        Column(Modifier.fillParentMaxHeight(if (unsure.size + failed.size + rest > 0) 0.65f else 1f)) {
                            Summary(saved.size, place)
                            Results(saved, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                    sections()
                }
                actions()
            }
        }
    }
}

@Composable
private fun FinishedActions(
    saved: Int,
    rest: Int,
    onContinue: () -> Unit,
    onCropAgain: (() -> Unit)?,
    onRedo: (() -> Unit)?,
    onDone: () -> Unit,
    onDownload: (() -> Unit)?,
) {
    val canDownload = onDownload != null && saved > 0
    Column(Modifier.widthIn(max = MaxActionWidth).fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(8.dp)) {
        if (canDownload) PrimaryAction(stringResource(Res.string.download_all), onDownload)
        if (rest > 0) {
            val label = pluralStringResource(Res.plurals.continue_rest, rest, rest)
            if (canDownload) SecondaryAction(label, onContinue) else PrimaryAction(label, onContinue, icon = Res.drawable.ic_crop)
        }
        if (saved > 0 && onCropAgain != null) SecondaryAction(stringResource(Res.string.crop_again), onCropAgain)
        if (saved > 0 && onRedo != null) SecondaryAction(pluralStringResource(Res.plurals.delete_and_redo, saved), onRedo)
        if (rest > 0 || canDownload) {
            SecondaryAction(stringResource(Res.string.done), onDone)
        } else {
            PrimaryAction(stringResource(Res.string.done), onDone, icon = Res.drawable.ic_check)
        }
    }
}

@Composable
private fun Summary(saved: Int, place: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(pluralStringResource(Res.plurals.result_saved, saved, saved), style = MaterialTheme.typography.headlineLargeEmphasized)
        if (saved > 0) {
            Spacer(Modifier.height(4.dp))
            Text(place, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** The cropped images in a row, each of them whole, on the same ground as in the editor. */
@Composable
private fun Results(saved: List<BatchItem>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    if (saved.isEmpty()) {
        Box(modifier, Alignment.Center) {
            HeroShape(Res.drawable.ic_alert, MaterialShapes.SoftBurst, 128.dp, colors.errorContainer, colors.onErrorContainer)
        }
        return
    }
    BoxWithConstraints(modifier.clip(MaterialTheme.shapes.extraLarge).background(colors.surfaceContainerHighest)) {
        // The next one peeks in, to show that there are more.
        val widest = (maxWidth - 32.dp) * if (saved.size > 1) 0.85f else 1f
        val highest = maxHeight - 32.dp
        LazyRow(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(saved, key = { it.index }) { item ->
                val outcome = item.outcome as? Outcome.Saved ?: return@items
                val (width, height) = outcome.crop.outputSize
                // Small results are not blown up.
                val pixel = minOf(widest / width, highest / height, LARGEST_PIXEL)
                Preview(outcome.result, stringResource(Res.string.result_preview, item.index + 1), Modifier.size(pixel * width, pixel * height))
            }
        }
    }
}

private val LARGEST_PIXEL = 2.dp

/** A titled list of images. They can be tapped if there is an [onClick]. */
private fun LazyListScope.section(
    title: StringResource,
    items: List<BatchItem>,
    onClick: ((BatchItem) -> Unit)? = null,
    detail: @Composable (BatchItem) -> String,
) {
    if (items.isEmpty()) return
    item {
        Text(
            stringResource(title, items.size),
            Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
            style = MaterialTheme.typography.titleSmallEmphasized,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    itemsIndexed(items) { index, item ->
        val name = stringResource(Res.string.thumbnail, item.index + 1)
        val shapes = ListItemDefaults.segmentedShapes(index, items.size)
        val colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        val image = @Composable {
            Thumbnail((item.outcome as? Outcome.Saved)?.result ?: item.source, name, Modifier.size(56.dp).clip(MaterialTheme.shapes.medium))
        }
        val supporting = @Composable { Text(detail(item)) }
        if (onClick == null) {
            SegmentedListItem(shapes, colors = colors, leadingContent = image, supportingContent = supporting) { Text(name) }
        } else {
            SegmentedListItem({ onClick(item) }, shapes, colors = colors, leadingContent = image, supportingContent = supporting) { Text(name) }
        }
    }
}
