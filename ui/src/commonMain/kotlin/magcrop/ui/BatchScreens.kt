package magcrop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
            Text(
                stringResource(if (progress.cancelling) Res.string.cancelling else Res.string.exporting),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(Modifier.widthIn(max = MaxActionWidth)) {
            SecondaryAction(stringResource(Res.string.cancel), onCancel, enabled = !progress.cancelling)
        }
    }
}

@Composable
fun FinishedScreen(
    session: Session,
    onReview: (BatchItem) -> Unit,
    onContinue: () -> Unit,
    onRedo: () -> Unit,
    onDone: () -> Unit,
    onDownload: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val saved = session.items.count { it.outcome is Outcome.Saved }
    val unsure = session.items.filter { (it.outcome as? Outcome.Saved)?.needsReview == true }
    val failed = session.items.filter { it.outcome is Outcome.Failed }
    val skipped = session.items.filter { it.outcome == Outcome.Skipped }
    val unprocessed = session.items.filter { it.outcome == null }
    val rest = skipped.size + unprocessed.size

    AdaptiveLayout(modifier.padding(horizontal = 16.dp)) { sideBySide ->
        val sections: LazyListScope.() -> Unit = {
            section(Res.string.result_unsure, unsure, onReview) { stringResource(Res.string.review_hint) }
            section(Res.string.result_failed, failed) { stringResource((it.outcome as Outcome.Failed).reason) }
            section(Res.string.result_skipped, skipped) { stringResource(Res.string.size, it.size!!.width, it.size.height) }
            section(Res.string.result_unprocessed, unprocessed) { stringResource(Res.string.size, it.size!!.width, it.size.height) }
        }
        val list = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        if (sideBySide && unsure.size + failed.size + rest > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = list, content = sections)
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState()), Alignment.Center) { Summary(saved, onDownload != null) }
                    FinishedActions(saved, rest, onContinue, onRedo, onDone, onDownload)
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LazyColumn(Modifier.weight(1f).widthIn(max = MaxListWidth).fillMaxWidth(), verticalArrangement = list) {
                    item { Summary(saved, onDownload != null) }
                    sections()
                }
                FinishedActions(saved, rest, onContinue, onRedo, onDone, onDownload)
            }
        }
    }
}

@Composable
private fun FinishedActions(saved: Int, rest: Int, onContinue: () -> Unit, onRedo: () -> Unit, onDone: () -> Unit, onDownload: (() -> Unit)?) {
    val canDownload = onDownload != null && saved > 0
    Column(Modifier.widthIn(max = MaxActionWidth).fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(8.dp)) {
        if (canDownload) PrimaryAction(stringResource(Res.string.download_all), onDownload)
        if (rest > 0) {
            val label = pluralStringResource(Res.plurals.continue_rest, rest, rest)
            if (canDownload) SecondaryAction(label, onContinue) else PrimaryAction(label, onContinue, icon = Res.drawable.ic_crop)
        }
        if (saved > 0) SecondaryAction(stringResource(Res.string.delete_and_redo), onRedo)
        if (rest > 0 || canDownload) {
            SecondaryAction(stringResource(Res.string.done), onDone)
        } else {
            PrimaryAction(stringResource(Res.string.done), onDone, icon = Res.drawable.ic_check)
        }
    }
}

@Composable
private fun Summary(saved: Int, downloads: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (saved > 0) {
            HeroShape(Res.drawable.ic_check, MaterialShapes.Cookie12Sided, 128.dp, colors.primaryContainer, colors.onPrimaryContainer)
        } else {
            HeroShape(Res.drawable.ic_alert, MaterialShapes.SoftBurst, 128.dp, colors.errorContainer, colors.onErrorContainer)
        }
        Spacer(Modifier.height(24.dp))
        Text(pluralStringResource(Res.plurals.result_saved, saved, saved), style = MaterialTheme.typography.headlineLargeEmphasized)
        if (saved > 0) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(if (downloads) Res.string.result_ready else Res.string.result_folder), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        }
    }
}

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
