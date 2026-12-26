package magcrop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The whole app. [onPick] opens the image picker of the platform, [hint] names another way to add images. */
@Composable
fun App(model: CropController, onPick: () -> Unit, hint: StringResource) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model.notice) {
        val notice = model.notice ?: return@LaunchedEffect
        val action = notice.result?.let { getString(Res.string.delete_result) }
        val answer = snackbar.showSnackbar(getString(notice.text, notice.count), action, duration = SnackbarDuration.Long)
        model.notice = null
        if (answer == SnackbarResult.ActionPerformed) notice.result?.let(model::deleteResult)
    }
    // Keep clear of the actions, which are below the image on narrow windows and beside it on wide ones.
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.toSize().toDpSize() }
    val snackbarSpace = if (fitsSideBySide(window.width, window.height)) 16.dp else 176.dp
    Scaffold(snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = snackbarSpace)) }) { insets ->
        val inner = Modifier.padding(insets)
        val screen = model.screen
        Entrance(screen::class) {
            when (screen) {
                Screen.Start -> StartScreen(onPick, hint, inner)
                Screen.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { ContainedLoadingIndicator(Modifier.size(96.dp)) }
                is Screen.Editing -> EditorScreen(screen.editor, model.settings, model.saved, model.saving, model::back, model::select, model::export, inner)
                is Screen.Exporting -> ExportingScreen(screen, model::cancelExport, inner)
                is Screen.Finished -> FinishedScreen(screen.session, model::review, model::continueRest, model::deleteAndRedo, model::back, if (model.downloads) model::downloadResults else null, inner)
            }
        }
    }
}

/**
 * Springs a new screen into place.
 *
 * The previous screen is not animated out, so its image is released immediately.
 */
@Composable
private fun Entrance(target: Any, content: @Composable () -> Unit) = key(target) {
    val progress = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(Unit) { progress.animateTo(1f, spec) }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = progress.value.coerceIn(0f, 1f)
            scaleX = 0.94f + 0.06f * progress.value
            scaleY = scaleX
        },
    ) { content() }
}

@Composable
private fun StartScreen(onPick: () -> Unit, hint: StringResource, modifier: Modifier = Modifier) {
    AdaptiveLayout(modifier.padding(24.dp)) { sideBySide ->
        if (sideBySide) {
            Row(Modifier.widthIn(max = 960.dp), Arrangement.spacedBy(48.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f), Alignment.Center) { Welcome(if (this@AdaptiveLayout.maxHeight < 480.dp) 112.dp else 184.dp) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { PickAction(onPick, hint) }
            }
        } else {
            Column(Modifier.widthIn(max = MaxActionWidth), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f), Alignment.Center) { Welcome(184.dp) }
                PickAction(onPick, hint)
            }
        }
    }
}

@Composable
private fun Welcome(iconSize: Dp) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        HeroShape(Res.drawable.ic_crop, MaterialShapes.Cookie9Sided, iconSize, colors.primaryContainer, colors.onPrimaryContainer)
        Spacer(Modifier.height(iconSize / 6))
        Text(stringResource(Res.string.app_name), style = MaterialTheme.typography.displayMediumEmphasized)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(Res.string.tagline),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PickAction(onPick: () -> Unit, hint: StringResource) {
    PrimaryAction(stringResource(Res.string.pick), onPick, icon = Res.drawable.ic_images)
    Spacer(Modifier.height(16.dp))
    Text(
        stringResource(hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}
