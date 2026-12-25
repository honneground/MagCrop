package magcrop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
fun ExportingScreen(progress: Screen.Exporting, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    Column(modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(stringResource(R.string.progress, progress.done, progress.total), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(24.dp))
        LinearProgressIndicator(progress = { progress.done / progress.total.toFloat() }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(24.dp))
        OutlinedButton(onClick = onCancel, enabled = !progress.cancelling) {
            Text(stringResource(if (progress.cancelling) R.string.cancelling else R.string.cancel))
        }
    }
}

@Composable
fun FinishedScreen(
    session: Session,
    onContinue: () -> Unit,
    onRedo: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saved = session.items.count { it.outcome is Outcome.Saved }
    val failed = session.items.filter { it.outcome is Outcome.Failed }
    val skipped = session.items.filter { it.outcome == Outcome.Skipped }
    val unprocessed = session.items.filter { it.outcome == null }
    val rest = skipped.size + unprocessed.size

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(Modifier.padding(top = 32.dp, bottom = 12.dp)) {
                    Text(stringResource(R.string.result_saved, saved), style = MaterialTheme.typography.headlineMedium)
                    if (saved > 0) Text(stringResource(R.string.result_folder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            section(R.string.result_failed, failed) { stringResource((it.outcome as Outcome.Failed).reason) }
            section(R.string.result_skipped, skipped) { stringResource(R.string.size, it.size!!.width, it.size.height) }
            section(R.string.result_unprocessed, unprocessed) { stringResource(R.string.size, it.size!!.width, it.size.height) }
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(8.dp)) {
            if (rest > 0) {
                Button(onClick = onContinue, Modifier.fillMaxWidth()) { Text(stringResource(R.string.continue_rest, rest)) }
            }
            if (saved > 0) {
                OutlinedButton(onClick = onRedo, Modifier.fillMaxWidth()) { Text(stringResource(R.string.delete_and_redo)) }
            }
            if (rest > 0) {
                TextButton(onClick = onDone, Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
            } else {
                Button(onClick = onDone, Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
            }
        }
    }
}

private fun LazyListScope.section(title: Int, items: List<BatchItem>, detail: @Composable (BatchItem) -> String) {
    if (items.isEmpty()) return
    item { Text(stringResource(title, items.size), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
    items(items) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val name = stringResource(R.string.thumbnail, it.index + 1)
            Thumbnail(it, name, Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.padding(start = 12.dp)) {
                Text(name)
                Text(detail(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
