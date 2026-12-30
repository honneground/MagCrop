package magcrop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val ActionsHeight = 128.dp

/** Tells what is new, and downloads and installs it. */
@Composable
fun UpdateDialog(updates: UpdateCheck) {
    val available = (updates.status as? UpdateStatus.Available)?.release
    // Stays the same while the dialog disappears.
    val latest = remember { arrayOfNulls<Release>(1) }
    if (available != null) latest[0] = available
    val release = latest[0] ?: return
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = available != null && updates.isShown
    if (!visible.currentState && !visible.targetState) return
    val motion = MaterialTheme.motionScheme
    // The window always fills the screen. If it had the size of its content, the system would move it with every change, out of step with what is drawn.
    Dialog(updates::dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().pointerInput(updates) { detectTapGestures { updates.dismiss() } }.padding(24.dp), Alignment.Center) {
            AnimatedVisibility(
                visible,
                // Taps on the card do not reach what is behind it.
                Modifier.widthIn(max = 440.dp).pointerInput(Unit) { detectTapGestures {} },
                enter = scaleIn(motion.defaultSpatialSpec(), 0.9f) + fadeIn(motion.defaultEffectsSpec()),
                exit = scaleOut(motion.fastEffectsSpec(), 0.9f) + fadeOut(motion.fastEffectsSpec()),
            ) { News(updates, release) }
        }
    }
}

@Composable
private fun News(updates: UpdateCheck, release: Release) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraLargeIncreased, color = colors.surfaceContainerHigh) {
        Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterHorizontally,
            ) {
                HeroShape(Res.drawable.ic_download, MaterialShapes.Cookie9Sided, 80.dp, colors.primaryContainer, colors.onPrimaryContainer)
                Text(
                    stringResource(Res.string.update_available, release.version),
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    textAlign = TextAlign.Center,
                )
                Surface(shape = CircleShape, color = colors.secondaryContainer) {
                    Text(
                        listOf("${updates.version} → ${release.version}", release.date).filter { it.isNotEmpty() }.joinToString(" · "),
                        Modifier.padding(16.dp, 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (release.notes.isNotEmpty()) {
                    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.largeIncreased, colors.surfaceBright) {
                        Text(release.notes, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            // The progress of a download changes without a fade. There is always room for it, so that nothing moves when it starts.
            Swap(updates.step, key = { it::class }) { step ->
                Column(Modifier.fillMaxWidth().heightIn(ActionsHeight), Arrangement.Bottom, Alignment.CenterHorizontally) {
                    InstallProgress(step, updates.canInstall)
                    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) { Actions(updates, release, step) }
                }
            }
        }
    }
}

@Composable
private fun Actions(updates: UpdateCheck, release: Release, step: InstallStep) {
    val browser = LocalUriHandler.current
    when {
        // The way that always works.
        !updates.canInstall -> PrimaryAction(stringResource(Res.string.open_release), { browser.openUri(release.page) }, icon = Res.drawable.ic_open)
        step is InstallStep.Downloading || step == InstallStep.Verifying ->
            return SecondaryAction(stringResource(Res.string.cancel), updates::cancel, enabled = step is InstallStep.Downloading)
        step == InstallStep.Restarting -> return
        step == InstallStep.NeedsPermission -> PrimaryAction(stringResource(Res.string.allow), updates::askForPermission, icon = Res.drawable.ic_open)
        step is InstallStep.Failed -> {
            PrimaryAction(stringResource(Res.string.try_again), updates::install, icon = Res.drawable.ic_refresh)
            TextButton({ browser.openUri(release.page) }, ButtonDefaults.shapes()) { Text(stringResource(Res.string.open_release)) }
        }
        else -> PrimaryAction(
            stringResource(if (updates.isDownloaded) Res.string.install else Res.string.download_install),
            updates::install,
            icon = Res.drawable.ic_download,
        )
    }
    TextButton(updates::dismiss, ButtonDefaults.shapes()) { Text(stringResource(Res.string.later)) }
}

@Composable
private fun InstallProgress(step: InstallStep, canInstall: Boolean) {
    val text = when (step) {
        InstallStep.NotStarted -> if (canInstall) return else stringResource(Res.string.update_by_hand)
        is InstallStep.Downloading ->
            if (step.total > 0) stringResource(Res.string.downloading_size, megabytes(step.done), megabytes(step.total)) else stringResource(Res.string.downloading)
        InstallStep.Verifying -> stringResource(Res.string.verifying)
        InstallStep.NeedsPermission -> stringResource(Res.string.update_permission)
        InstallStep.Confirming -> stringResource(Res.string.update_confirming)
        InstallStep.Restarting -> stringResource(Res.string.update_restarting)
        is InstallStep.Failed -> stringResource(
            when (step.reason) {
                InstallFailure.DOWNLOAD -> Res.string.update_not_downloaded
                InstallFailure.UNTRUSTED -> Res.string.update_untrusted
                InstallFailure.REPLACE -> Res.string.update_not_replaced
            },
        )
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        val color = if (step is InstallStep.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        // Digits of the same width keep the text still while they change.
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), textAlign = TextAlign.Center)
        if (step is InstallStep.Downloading && step.total > 0) {
            val shown by animateFloatAsState((step.done.toFloat() / step.total).coerceIn(0f, 1f), MaterialTheme.motionScheme.slowEffectsSpec())
            LinearWavyProgressIndicator({ shown.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        } else if (step is InstallStep.Downloading || step == InstallStep.Verifying) {
            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

private fun megabytes(bytes: Long): String = (bytes / 100_000f).roundToInt().let { "${it / 10}.${it % 10}" }
