package magcrop.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private val model: CropViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openShared(intent)
        setContent { MagCropTheme { App(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openShared(intent)
    }

    private fun openShared(intent: Intent) {
        val stream = Intent.EXTRA_STREAM
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, stream, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, stream, Uri::class.java)
            else -> null
        }
        model.open(uris.orEmpty())
    }
}

@Composable
private fun App(model: CropViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(model.notice) {
        val notice = model.notice ?: return@LaunchedEffect
        val action = notice.result?.let { resources.getString(R.string.delete_result) }
        val answer = snackbar.showSnackbar(resources.getString(notice.text, notice.count), action, duration = SnackbarDuration.Long)
        model.notice = null
        if (answer == SnackbarResult.ActionPerformed) notice.result?.let(model::deleteResult)
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = 176.dp)) }) { insets ->
        val inner = Modifier.padding(insets)
        BackHandler(enabled = model.screen != Screen.Start, onBack = model::back)
        val screen = model.screen
        Entrance(screen::class) {
            when (screen) {
                Screen.Start -> StartScreen(model::open, inner)
                Screen.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { ContainedLoadingIndicator(Modifier.size(96.dp)) }
                is Screen.Editing -> EditorScreen(screen.editor, model.saving, model::back, model::select, model::export, inner)
                is Screen.Exporting -> ExportingScreen(screen, model::cancelExport, inner)
                is Screen.Finished -> FinishedScreen(screen.session, model::continueRest, model::deleteAndRedo, model::back, inner)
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
private fun StartScreen(onPicked: (List<Uri>) -> Unit, modifier: Modifier = Modifier) {
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), onPicked)
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f), Alignment.Center) {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                HeroShape(R.drawable.ic_crop, MaterialShapes.Cookie9Sided, 184.dp, colors.primaryContainer, colors.onPrimaryContainer)
                Spacer(Modifier.height(32.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displayMediumEmphasized)
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        PrimaryAction(
            stringResource(R.string.pick),
            onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            icon = R.drawable.ic_images,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.share_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
