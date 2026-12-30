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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import magcrop.ui.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** By default, messages have the opposite brightness of the app. In the dark, that dazzles. */
@Composable
private fun Message(data: SnackbarData) {
    val colors = MaterialTheme.colorScheme
    if (colors.surface.luminance() < 0.5f) Snackbar(data, containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer, actionColor = colors.primary)
    else Snackbar(data)
}

/**
 * The whole app. [onPick] opens the image picker of the platform, [hint] names another way to add images.
 *
 * [updates] is null where the app is always the newest version.
 */
@Composable
fun App(model: CropController, onPick: () -> Unit, hint: StringResource, updates: UpdateCheck? = null) {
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
    // Texts take a moment to load the first time, so these are ready before they are needed.
    val openingImage = stringResource(Res.string.opening_image)
    val openingImages = stringResource(Res.string.opening_images)
    // The settings are lighter blocks on a darker ground.
    val ground = MaterialTheme.colorScheme.run { if (model.screen == Screen.Settings) surfaceContainer else background }
    Scaffold(snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = snackbarSpace)) { Message(it) } }, containerColor = ground) { insets ->
        val inner = Modifier.padding(insets)
        val screen = model.screen
        val opening = (screen as? Screen.Loading)?.let { if (it.count == 1) openingImage else openingImages }
        if (screen == Screen.Start || screen is Screen.Loading && screen.fromStart) Entrance(Screen.Start) {
            StartScreen(onPick, hint, opening, inner)
            if (opening == null) Box(inner.fillMaxSize().padding(8.dp), Alignment.TopEnd) {
                IconButton(model::showSettings, IconButtonDefaults.shapes()) { Icon(painterResource(Res.drawable.ic_settings), stringResource(Res.string.settings)) }
            }
        }
        // Shown at once, because there may be no time to draw an entrance before the work starts.
        else if (opening != null) LoadingScreen(opening, inner)
        else Entrance(screen::class) {
            when (screen) {
                Screen.Start, is Screen.Loading -> Unit
                Screen.Settings -> SettingsScreen(model.settings, updates, model::back, inner)
                is Screen.Editing -> EditorScreen(screen.editor, model.settings, model.saved, model.saving, model::back, model::select, model::export, inner)
                is Screen.Exporting -> ExportingScreen(screen, model::cancelExport, inner)
                is Screen.Finished -> FinishedScreen(screen.session, model.downloads, model::review, model::continueRest, model::cropAgain, model::deleteAndRedo, model::leave, model::downloadResults, inner)
            }
        }
    }
    if (updates != null) UpdateDialog(updates)
}

/**
 * Springs a new screen into place. It is visible from the first frame, because the next one can take a while.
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
            scaleX = 0.94f + 0.06f * progress.value
            scaleY = scaleX
        },
    ) { content() }
}

@Composable
private fun LoadingScreen(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        CropHero(184.dp, busy = true)
        Text(text, style = MaterialTheme.typography.titleLargeEmphasized)
    }
}

/** While images are being opened, [opening] says so and the symbol moves. */
@Composable
private fun StartScreen(onPick: () -> Unit, hint: StringResource, opening: String?, modifier: Modifier = Modifier) {
    AdaptiveLayout(modifier.padding(24.dp)) { sideBySide ->
        if (sideBySide) {
            Row(Modifier.widthIn(max = 960.dp), Arrangement.spacedBy(48.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f), Alignment.Center) { Welcome(if (this@AdaptiveLayout.maxHeight < 480.dp) 112.dp else 184.dp, opening != null) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { PickAction(onPick, hint, opening) }
            }
        } else {
            Column(Modifier.widthIn(max = MaxActionWidth), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f), Alignment.Center) { Welcome(184.dp, opening != null) }
                PickAction(onPick, hint, opening)
            }
        }
    }
}

@Composable
private fun Welcome(iconSize: Dp, busy: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        CropHero(iconSize, busy)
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
private fun PickAction(onPick: () -> Unit, hint: StringResource, opening: String?) {
    PrimaryAction(opening ?: stringResource(Res.string.pick), onPick, enabled = opening == null, icon = Res.drawable.ic_images)
    Spacer(Modifier.height(16.dp))
    Text(
        stringResource(hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}
